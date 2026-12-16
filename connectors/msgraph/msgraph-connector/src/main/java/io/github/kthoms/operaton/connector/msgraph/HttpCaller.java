/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import io.github.kthoms.operaton.connector.msgraph.internal.Limits;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends HTTP requests with the connector's timeouts and the bounded retry of throttled (429) and
 * transient (502, 503, 504, I/O) failures. Redirects are never followed here, the caller decides.
 *
 * <p>What is retried: HTTP 429 for every method, because Graph documents it as a throttled request
 * that failed (https://learn.microsoft.com/en-us/graph/throttling); HTTP 502, 503, 504 and I/O
 * failures only for idempotent requests, because nothing documents that the request was not
 * executed (a POST, or an upload that must not overwrite or duplicate, may have been). The wait is the service's {@code Retry-After}, else {@code retry-delay} doubled
 * per retry; a wait above {@code max-retry-wait} ends the retries.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state.
 */
final class HttpCaller {

    private static final Logger LOG = LoggerFactory.getLogger(HttpCaller.class);

    /** An HTTP answer with the body read completely (never above the cap). */
    record Raw(int status, HttpHeaders headers, byte[] body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }

        boolean redirect() {
            return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
        }
    }

    private final String description;
    private final HttpClient client;
    private final int maxRetries;
    private final Duration retryDelay;
    private final Duration maxRetryWait;
    private final Duration maxCallDuration;
    private final Duration timeout;
    private final Sleeper sleeper;

    HttpCaller(String description, GraphAccountConfig config, Sleeper sleeper) {
        this.description = description;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout());
        if (config.getTrustStore() != null && !config.getTrustStore().isBlank()) {
            builder.sslContext(sslContext(config));
        }
        this.client = builder.build();
        this.maxRetries = config.getMaxRetries();
        this.retryDelay = config.getRetryDelay();
        this.maxRetryWait = config.getMaxRetryWait();
        this.maxCallDuration = config.getMaxCallDuration();
        this.timeout = config.getRequestTimeout();
        this.sleeper = sleeper;
    }

    /** An SSL context that trusts exactly the certificates of the configured trust store. */
    private static SSLContext sslContext(GraphAccountConfig config) {
        String where = "trust-store '" + config.getTrustStore() + "'";
        try (InputStream in = Files.newInputStream(Path.of(config.getTrustStore()))) {
            KeyStore store = KeyStore.getInstance(config.getTrustStoreType());
            String password = config.getTrustStorePassword();
            store.load(in, password == null ? null : password.toCharArray());
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, factory.getTrustManagers(), null);
            return context;
        } catch (IOException | GeneralSecurityException e) {
            throw new GraphException(
                    "Cannot load the " + where + " (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    /**
     * Sends {@code request}, retrying as described above.
     *
     * @param idempotent whether repeating the request after an unknown outcome is safe
     * @param maxBytes the body cap; a larger body fails with {@link GraphException}
     * @return the last answer, successful or not
     */
    Raw send(HttpRequest request, boolean idempotent, long maxBytes) {
        return send(request, idempotent, maxBytes, newBudget());
    }

    /** The budget of one connector call: {@code max-call-duration}, started now. */
    CallBudget newBudget() {
        return new CallBudget(maxCallDuration, timeout);
    }

    /** Like {@link #send(HttpRequest, boolean, long)} within the budget of a call that makes several requests. */
    Raw send(HttpRequest request, boolean idempotent, long maxBytes, CallBudget budget) {
        return send(request, idempotent, maxBytes, maxRetries, maxRetryWait, budget);
    }

    /** Like {@link #send(HttpRequest, boolean, long, CallBudget)} with its own retry limits (used while a lock is held). */
    Raw send(
            HttpRequest request,
            boolean idempotent,
            long maxBytes,
            int maxRetries,
            Duration maxRetryWait,
            CallBudget budget) {
        if (!budget.mayStartRequest()) {
            throw new GraphException("Cannot call " + description + ": the max-call-duration " + budget.max()
                    + " of the call is used up by earlier requests of the same call");
        }
        int retries = 0;
        while (true) {
            Raw raw = null;
            GraphException failure = null;
            try {
                raw = attempt(request, maxBytes);
            } catch (TransportException e) {
                failure = e.toGraph(description);
                if (!idempotent) {
                    throw failure;
                }
            }
            Duration requested = raw == null ? null : retryAfter(raw.headers());
            if (raw != null && !retryable(raw.status(), idempotent)) {
                return raw;
            }
            Duration wait = requested != null ? requested : retryDelay.multipliedBy(1L << Math.min(retries, 20));
            boolean overBudget = budget.cannotAfford(wait);
            if (retries >= maxRetries || wait.compareTo(maxRetryWait) > 0 || overBudget) {
                if (overBudget && retries < maxRetries && wait.compareTo(maxRetryWait) <= 0) {
                    LOG.warn(
                            "{} answered {}; not retrying: another attempt after {} could pass max-call-duration {}",
                            description,
                            raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                            wait,
                            budget.max());
                }
                if (raw != null) {
                    return raw;
                }
                throw failure;
            }
            retries++;
            LOG.warn(
                    "{} answered {}; retry {}/{} after {}",
                    description,
                    raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                    retries,
                    maxRetries,
                    wait);
            budget.slept(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new GraphException("Interrupted while waiting to retry " + description, e);
            }
        }
    }

    private static boolean retryable(int status, boolean idempotent) {
        return status == 429 || (idempotent && (status == 502 || status == 503 || status == 504));
    }

    private Raw attempt(HttpRequest request, long maxBytes) throws TransportException {
        try {
            Limits.requireSupported("The read limit", maxBytes);
            HttpResponse<byte[]> response = sendWithin(client, request, info -> new CappedBody((int) maxBytes + 1));
            byte[] body = response.body();
            if (body.length > maxBytes) {
                throw new GraphException(
                        "The response of " + description + " is larger than the allowed " + maxBytes + " bytes");
            }
            return new Raw(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphException("Interrupted while calling " + description, e);
        } catch (IOException e) {
            throw new TransportException(e);
        }
    }

    /** An I/O failure of one attempt, the only failure that is retried. */
    private static final class TransportException extends Exception {
        private static final long serialVersionUID = 1L;

        TransportException(IOException cause) {
            super(cause);
        }

        GraphException toGraph(String description) {
            return new GraphException(
                    "Cannot call " + description + ": " + getCause().getClass().getSimpleName()
                            + " (check the URL, the network and the timeouts)",
                    getCause());
        }
    }

    /** The wait the service asked for in {@code Retry-After} (seconds or an HTTP date), or {@code null}. */
    static Duration retryAfter(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("Retry-After");
        if (value.isEmpty()) {
            return null;
        }
        String text = value.get().trim();
        try {
            double seconds = Double.parseDouble(text);
            if (!Double.isFinite(seconds) || seconds < 0) {
                LOG.warn("Ignoring a Retry-After value that is not a finite, non-negative number of seconds");
                return null;
            }
            return Duration.ofMillis((long) Math.ceil(Math.min(seconds, 31_536_000d) * 1000));
        } catch (NumberFormatException notSeconds) {
            try {
                Duration until = Duration.between(
                        ZonedDateTime.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                return until.isNegative() ? Duration.ZERO : until;
            } catch (DateTimeParseException notDate) {
                LOG.warn("Ignoring an unparseable Retry-After value");
                return null;
            }
        }
    }

    /**
     * Sends {@code request} and waits for the complete answer, body included, for at most the request's
     * timeout. {@code HttpRequest.Builder.timeout} alone only bounds the wait for the response headers, so a
     * server that sends them and then stalls the body would block the calling thread forever.
     *
     * @throws HttpTimeoutException when the whole answer does not arrive in time; the exchange is
     *     cancelled, which closes its connection
     */
    private static <T> HttpResponse<T> sendWithin(
            HttpClient client, HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        Duration deadline = request.timeout()
                .orElseThrow(() -> new IllegalArgumentException("the request has no timeout to bound the exchange"));
        return awaitWithin(client.sendAsync(request, handler), deadline);
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}. The deadline and the completion of the exchange
     * exclude each other: {@link CompletableFuture#cancel} succeeds only on a future that is not complete yet,
     * so an answer that arrived in full at the very moment the deadline passed is returned, never discarded
     * (discarding it would make the caller repeat a request the server has already carried out).
     */
    static <T> HttpResponse<T> awaitWithin(CompletableFuture<HttpResponse<T>> exchange, Duration deadline)
            throws IOException, InterruptedException {
        try {
            return exchange.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            if (exchange.cancel(true)) {
                throw new HttpTimeoutException("request timed out: no complete response (headers and body) within "
                        + deadline.toMillis() + " ms");
            }
            // lost the race: the exchange completed (or failed) before it could be cancelled, take its outcome
            return outcome(exchange);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static <T> HttpResponse<T> outcome(CompletableFuture<HttpResponse<T>> done)
            throws IOException, InterruptedException {
        try {
            return done.get();
        } catch (ExecutionException e) {
            throw failure(e);
        }
    }

    private static IOException failure(ExecutionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        // like HttpClient.send: anything else (a failing body handler, say) is an I/O failure to the caller
        return new IOException("the HTTP exchange failed", cause);
    }

    /** Collects the first {@code keep} bytes of a body, then cancels the rest of it. */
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
