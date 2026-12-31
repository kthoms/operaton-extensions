/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.internal;

import com.nimbusds.jose.jwk.JWKSet;
import io.github.kthoms.operaton.connector.jwt.JwtConnectorException;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The JWK set of one configured {@code jwks-url}, fetched on first use and cached: one set per
 * configured key, so the cache is bounded by the configuration. A set older than {@code
 * jwks-cache-ttl} is fetched again before it is used; a token whose {@code kid} the cached set does
 * not know triggers one early fetch, at most once per {@code jwks-refresh-min-interval} (key
 * rotation). Every failure to fetch or read the set is a {@link JwtConnectorException}: the task
 * fails and the engine retries it; an expired set is never used.
 *
 * <p>Answers are size-bounded ({@value #MAX_JWKS_BYTES} bytes, {@value #MAX_KEYS} keys), redirects
 * are not followed, and one request is bounded by {@code request-timeout}, the body read included.
 * Private members of a published set are dropped. Thread-safe: fetches are serialised per source.
 */
final class JwksSource {

    private static final Logger LOG = LoggerFactory.getLogger(JwksSource.class);

    /** The largest JWK set answer read. */
    static final int MAX_JWKS_BYTES = 256 * 1024;
    /** The most keys a JWK set may have. */
    static final int MAX_KEYS = 100;

    private final String keyName;
    private final URI uri;
    private final Duration requestTimeout;
    private final Duration ttl;
    private final Duration refreshMinInterval;
    private final Clock clock;
    private final HttpClient http;

    private JWKSet cached;
    private Instant fetchedAt;

    JwksSource(
            String keyName, URI uri, Duration requestTimeout, Duration ttl, Duration refreshMinInterval, Clock clock) {
        this.keyName = keyName;
        this.uri = uri;
        this.requestTimeout = requestTimeout;
        this.ttl = ttl;
        this.refreshMinInterval = refreshMinInterval;
        this.clock = clock;
        this.http = HttpClient.newBuilder()
                .connectTimeout(requestTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /**
     * The current set: the cached one while it is younger than the TTL, else a fresh one.
     *
     * @throws JwtConnectorException when the set cannot be fetched or read
     */
    synchronized JWKSet get() {
        Instant now = clock.instant();
        if (cached == null || !now.isBefore(fetchedAt.plus(ttl))) {
            fetch(now);
        }
        return cached;
    }

    /**
     * A fresh set for a token whose {@code kid} the current set does not know, or {@code null} when the
     * last fetch is younger than {@code jwks-refresh-min-interval} (the caller then rejects the token).
     *
     * @throws JwtConnectorException when the set cannot be fetched or read
     */
    synchronized JWKSet refreshForUnknownKey() {
        Instant now = clock.instant();
        if (cached != null && now.isBefore(fetchedAt.plus(refreshMinInterval))) {
            return null;
        }
        fetch(now);
        return cached;
    }

    private void fetch(Instant now) {
        String label = "JWKS of key '" + keyName + "'";
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("Accept", "application/jwk-set+json, application/json")
                .GET()
                .build();
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(request, info -> {
            long announced = info.headers().firstValueAsLong("Content-Length").orElse(-1);
            // an announced size above the limit is refused below without reading the body
            return new CappedBody(announced > MAX_JWKS_BYTES ? 1 : MAX_JWKS_BYTES + 1);
        });
        HttpResponse<byte[]> response;
        try {
            response = exchange.get(requestTimeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw new JwtConnectorException(
                    label + " was not answered completely within request-timeout " + requestTimeout, e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new JwtConnectorException(label + ": the fetch was interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) {
                throw error;
            }
            throw new JwtConnectorException(
                    label + " cannot be fetched: " + cause.getClass().getSimpleName(), cause);
        }
        if (response.statusCode() != 200) {
            throw new JwtConnectorException(label + " answered HTTP " + response.statusCode() + ", expected 200");
        }
        if (response.headers().firstValueAsLong("Content-Length").orElse(-1) > MAX_JWKS_BYTES
                || response.body().length > MAX_JWKS_BYTES) {
            throw new JwtConnectorException(label + " is larger than " + MAX_JWKS_BYTES + " bytes");
        }
        JWKSet set;
        try {
            set = JWKSet.parse(new String(response.body(), StandardCharsets.UTF_8));
        } catch (ParseException e) {
            // the parser's message can quote the answer: not chained
            throw new JwtConnectorException(label + " is not a JWK set (RFC 7517 section 5)");
        }
        if (set.getKeys().isEmpty()) {
            throw new JwtConnectorException(label + " has no keys");
        }
        if (set.getKeys().size() > MAX_KEYS) {
            throw new JwtConnectorException(label + " has " + set.getKeys().size() + " keys, more than " + MAX_KEYS);
        }
        cached = set.toPublicJWKSet();
        fetchedAt = now;
        LOG.debug("Fetched {} with {} keys", label, cached.getKeys().size());
    }

    /** Collects the first {@code keep} bytes of a body, then cancels the rest of it (as pagerduty's CappedBody). */
    private static final class CappedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int keep;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private Flow.Subscription subscription;

        CappedBody(int keep) {
            this.keep = keep;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                int take = Math.min(buffer.remaining(), keep - bytes.size());
                if (take > 0) {
                    byte[] chunk = new byte[take];
                    buffer.get(chunk);
                    bytes.write(chunk, 0, take);
                }
            }
            if (bytes.size() >= keep) {
                subscription.cancel();
                result.complete(bytes.toByteArray());
            }
        }

        @Override
        public void onError(Throwable failure) {
            result.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            result.complete(bytes.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }
}
