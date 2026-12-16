/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP calls of one channel: timeouts, the bounded retry on HTTP 429 (within {@code max-call-duration}) and error messages that
 * never contain a secret. Thread-safe: the {@link HttpClient} is, and this class holds no other
 * mutable state.
 */
final class HttpTransport {

    private static final Logger LOG = LoggerFactory.getLogger(HttpTransport.class);
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    static final int MAX_QUOTED_BODY = 300;

    /** An HTTP answer: status, headers and the body as text (cut at 1 MiB). */
    record Response(int status, HttpHeaders headers, String body) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }
    }

    private final String name;
    private final ChatChannelConfig config;
    private final ChatProvider provider;
    private final Sleeper sleeper;
    private final HttpClient client;

    HttpTransport(String name, ChatChannelConfig config, ChatProvider provider, Sleeper sleeper) {
        this.name = name;
        this.config = config;
        this.provider = provider;
        this.sleeper = sleeper;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .build();
    }

    Response post(URI uri, Map<String, String> headers, String body) {
        HttpRequest.Builder request = request(uri, headers)
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        return execute(request.build());
    }

    Response get(URI uri, Map<String, String> headers) {
        return execute(request(uri, headers).GET().build());
    }

    private HttpRequest.Builder request(URI uri, Map<String, String> headers) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(config.getRequestTimeout())
                .header("Accept", "application/json, text/plain");
        headers.forEach(request::header);
        return request;
    }

    private Response execute(HttpRequest request) {
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        int retries = 0;
        while (true) {
            Response response = send(request);
            if (response.status() != 429) {
                return response;
            }
            Duration requested = retryAfter(response.headers());
            Duration wait = requested != null ? requested : config.getRetryDelay();
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new ChatRateLimitedException(
                        describe() + " is rate limited and asks to wait " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait(),
                        requested);
            }
            if (retries >= config.getMaxRetries()) {
                throw new ChatRateLimitedException(
                        describe() + " is still rate limited (HTTP 429) after " + retries + " "
                                + (retries == 1 ? "retry" : "retries"),
                        requested);
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            // max-call-duration: the next attempt must be able to finish inside it, whatever it takes
            if (elapsed.plus(wait).plus(config.getRequestTimeout()).compareTo(config.getMaxCallDuration()) > 0) {
                throw new ChatRateLimitedException(
                        describe() + " is rate limited (HTTP 429) and another attempt after " + wait
                                + " could pass max-call-duration " + config.getMaxCallDuration(),
                        requested);
            }
            retries++;
            LOG.warn("{} answered HTTP 429; retry {}/{} after {}", describe(), retries, config.getMaxRetries(), wait);
            slept = slept.plus(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ChatException("Interrupted while waiting to retry " + describe(), e);
            }
        }
    }

    private Response send(HttpRequest request) {
        try {
            HttpResponse<byte[]> response = sendWithin(client, request, info -> new CappedBody(MAX_BODY_BYTES));
            String body = new String(response.body(), StandardCharsets.UTF_8);
            return new Response(response.statusCode(), response.headers(), body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ChatException("Interrupted while calling " + describe(), e);
        } catch (IOException e) {
            throw new ChatException(
                    "Cannot call " + describe() + ": " + e.getClass().getSimpleName()
                            + " (check the URL, the network and the timeouts)",
                    e);
        }
    }

    /** The wait the provider asked for ({@code Retry-After}, else Mattermost's {@code X-RateLimit-Reset}), or {@code null}. */
    static Duration retryAfter(HttpHeaders headers) {
        Optional<String> retryAfter = headers.firstValue("Retry-After");
        if (retryAfter.isPresent()) {
            return parseWait(retryAfter.get(), true);
        }
        Optional<String> reset = headers.firstValue("X-RateLimit-Reset");
        return reset.map(v -> parseWait(v, false)).orElse(null);
    }

    private static Duration parseWait(String value, boolean httpDateAllowed) {
        String text = value.trim();
        try {
            return Duration.ofMillis((long) Math.ceil(Double.parseDouble(text) * 1000));
        } catch (NumberFormatException notSeconds) {
            if (httpDateAllowed) {
                try {
                    Duration until = Duration.between(
                            ZonedDateTime.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
                    return until.isNegative() ? Duration.ZERO : until;
                } catch (DateTimeParseException notDate) {
                    LOG.warn("Ignoring the unparseable Retry-After value");
                }
            } else {
                LOG.warn("Ignoring the unparseable rate-limit reset value");
            }
            return null;
        }
    }

    /** A short description of the target without path or query: webhook URLs carry secrets there. */
    String describe() {
        return "chat channel '" + name + "' (" + provider.id() + ")";
    }

    /** {@code text} cut to a readable length and cleaned of this channel's secrets, for error messages. */
    String quote(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String cleaned = text.strip().replaceAll("\\s+", " ");
        for (String secret : config.secrets()) {
            cleaned = cleaned.replace(secret, "***");
        }
        if (cleaned.length() > MAX_QUOTED_BODY) {
            cleaned = cleaned.substring(0, MAX_QUOTED_BODY) + "...";
        }
        return cleaned;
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
