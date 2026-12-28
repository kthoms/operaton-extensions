/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The authenticated HTTP calls of one GraphQL endpoint (GraphQL over HTTP: {@code POST} of a JSON
 * body): the credentials (none, basic, bearer), one deadline per request that covers connecting,
 * the answer headers and the whole body, the bounded retries of HTTP 429, and error messages that
 * never contain a secret, a token, a query or data. Redirects are never followed, so credentials
 * cannot be sent to another host. Thread-safe: the {@link HttpClient} is.
 */
final class GraphqlHttp {

    private static final Logger LOG = LoggerFactory.getLogger(GraphqlHttp.class);

    /** The most bytes of an answer that are read; an answer over it fails the call. */
    static final int MAX_BODY_BYTES = 16 * 1024 * 1024;

    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,9}(\\.[0-9]{1,6})?");

    /** An HTTP answer: status, headers and the body bytes. */
    record Response(int status, HttpHeaders headers, byte[] body) {
        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private final String name;
    private final GraphqlEndpointConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient client;
    private final ExecutorService executor;
    private final URI uri;
    private final String staticAuthorization;
    private volatile boolean closed;

    GraphqlHttp(String name, GraphqlEndpointConfig config, Sleeper sleeper, Clock clock) {
        this.name = name;
        this.config = config;
        this.sleeper = sleeper;
        this.clock = clock;
        this.uri = URI.create(config.getUrl());
        this.staticAuthorization = switch (config.getAuthentication()) {
            case GraphqlEndpointConfig.AUTH_BASIC ->
                "Basic "
                        + Base64.getEncoder()
                                .encodeToString((config.getUsername() + ":" + config.getPassword())
                                        .getBytes(StandardCharsets.UTF_8));
            case GraphqlEndpointConfig.AUTH_BEARER -> "Bearer " + config.getToken();
            default -> null;
        };
        // The client's own threads come from an executor that close() can shut down: HttpClient has no close
        // before JDK 21, and the build target is 17.
        AtomicInteger threads = new AtomicInteger();
        this.executor = Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "graphql-" + name + "-http-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.client = HttpClient.newBuilder()
                .executor(executor)
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout())
                .build();
    }

    /**
     * Releases the client; later calls fail with a {@link GraphqlException}. On JDK 21 and later
     * the connections end at once ({@code HttpClient.shutdownNow()}) and calls in flight are cancelled;
     * before that the client's executor is shut down, which interrupts its threads and leaves the idle
     * connections to the client's own cleanup. Idempotent.
     */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        // JDK 21 and later: HttpClient.shutdownNow() ends the selector thread and the connections at once
        // (this class is compiled for 17, so it is looked up; on 17 the client ends with its executor).
        try {
            HttpClient.class.getMethod("shutdownNow").invoke(client);
        } catch (NoSuchMethodException e) {
            // JDK 17 to 20: no such method; the executor below is what can be released
            LOG.debug(
                    "GraphQL endpoint '{}': HttpClient.shutdownNow() is not available (JDK before 21); the"
                            + " client ends with its executor",
                    name);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new GraphqlException("GraphQL endpoint '" + name + "': closing the HTTP client failed", e);
        } finally {
            executor.shutdownNow();
        }
    }

    /** The configuration of the endpoint. */
    GraphqlEndpointConfig config() {
        return config;
    }

    /**
     * Posts one GraphQL request. Returns every answer with a 2xx status; any other answer is returned
     * too, except HTTP 429, which is retried up to {@code max-retries} times and then fails with a
     * {@link GraphqlApiException}. The caller decides what a non-2xx answer means.
     *
     * @param jsonBody the request body (a JSON object with {@code query}, and optionally {@code
     *     variables} and {@code operationName})
     * @param deadlineNanos the {@link System#nanoTime()} at which the call must be over
     */
    Response post(String jsonBody, long deadlineNanos) {
        String what = "GraphQL endpoint '" + name + "'";
        if (closed) {
            throw new GraphqlException(what + ": the endpoint is closed");
        }
        int retries = 0;
        while (true) {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                    .header("Accept", "application/graphql-response+json, application/json;q=0.9")
                    .header("Content-Type", "application/json; charset=utf-8");
            if (staticAuthorization != null) {
                request.header("Authorization", staticAuthorization);
            }
            config.getHeaders().forEach(request::header);
            request.POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            Response response = send(request.build(), what, deadlineNanos);
            if (response.status() != 429) {
                return response;
            }
            Duration requested = retryAfter(response.headers());
            Duration wait = requested != null ? requested : backoff(retries);
            String base = what + " answered HTTP 429 (too many requests)";
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new GraphqlApiException(
                        base + " and asks to wait " + wait + ", more than max-retry-wait " + config.getMaxRetryWait(),
                        429,
                        requested);
            }
            if (retries >= config.getMaxRetries()) {
                throw new GraphqlApiException(
                        base + ", still failing after " + retries + (retries == 1 ? " retry" : " retries"),
                        429,
                        requested);
            }
            if (wait.toNanos() >= deadlineNanos - System.nanoTime()) {
                throw new GraphqlApiException(
                        base + "; waiting " + wait + " to retry does not fit into the max-call-duration "
                                + config.getMaxCallDuration(),
                        429,
                        requested);
            }
            retries++;
            LOG.warn("{} answered HTTP 429; retry {}/{} after {}", what, retries, config.getMaxRetries(), wait);
            pause(wait, what);
        }
    }

    /** {@code retry-delay * 2^retry}, at most {@code max-retry-wait}. */
    Duration backoff(int retry) {
        long maxMillis = config.getMaxRetryWait().toMillis();
        long millis = config.getRetryDelay().toMillis();
        for (int i = 0; i < retry && millis < maxMillis; i++) {
            millis = Math.min(maxMillis, millis * 2);
        }
        return Duration.ofMillis(Math.min(millis, maxMillis));
    }

    private void pause(Duration wait, String what) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GraphqlException("Interrupted while waiting to retry a call of " + what, e);
        }
    }

    /**
     * One exchange under a single deadline that covers connecting, the headers and the whole body
     * ({@link HttpRequest#timeout} alone stops at the headers): {@code request-timeout}, or what is
     * left of the call's {@code max-call-duration} when that is less. On expiry the exchange is
     * cancelled.
     */
    private Response send(HttpRequest request, String what, long deadlineNanos) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0) {
            throw new GraphqlException(what + ": the call was not started, the max-call-duration "
                    + config.getMaxCallDuration() + " has expired");
        }
        long requestNanos = config.getRequestTimeout().toNanos();
        boolean callLimited = remaining < requestNanos;
        long limitNanos = Math.min(requestNanos, remaining);
        CompletableFuture<HttpResponse<byte[]>> exchange =
                client.sendAsync(request, responseInfo -> new LimitedBody(MAX_BODY_BYTES));
        try {
            HttpResponse<byte[]> response = exchange.get(limitNanos, TimeUnit.NANOSECONDS);
            return new Response(response.statusCode(), response.headers(), response.body());
        } catch (TimeoutException e) {
            exchange.cancel(true);
            if (callLimited) {
                throw new GraphqlException(
                        what + ": the call did not complete within the max-call-duration "
                                + config.getMaxCallDuration(),
                        e);
            }
            throw new GraphqlException(
                    what + ": the call did not complete within request-timeout " + config.getRequestTimeout()
                            + " (answer headers and body included)",
                    e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new GraphqlException("Interrupted while calling " + what, e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BodyTooLargeException) {
                throw new GraphqlException(
                        what + " answered with more than " + MAX_BODY_BYTES
                                + " bytes; narrow the selection set of the query",
                        cause);
            }
            if (cause instanceof IOException) {
                throw new GraphqlException(
                        "Cannot call " + what + ": " + cause.getClass().getSimpleName()
                                + " (check the url, the network and the timeouts)",
                        cause);
            }
            throw new GraphqlException(
                    "Calling " + what + " failed unexpectedly: "
                            + (cause == null ? e : cause).getClass().getSimpleName(),
                    cause == null ? e : cause);
        }
    }

    /** The wait in a {@code Retry-After} header (seconds or an HTTP date), or {@code null}. */
    Duration retryAfter(HttpHeaders headers) {
        Optional<String> value = headers.firstValue("Retry-After");
        if (value.isEmpty()) {
            return null;
        }
        String text = value.get().trim();
        if (SECONDS.matcher(text).matches()) {
            return Duration.ofMillis((long) Math.ceil(Double.parseDouble(text) * 1000));
        }
        try {
            Duration until = Duration.between(
                    ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
            return until.isNegative() ? Duration.ZERO : until;
        } catch (DateTimeParseException notDate) {
            // neither seconds nor an HTTP date (NaN, 5d, garbage): the backoff applies
            LOG.warn("Ignoring the unparseable Retry-After value of GraphQL endpoint '{}'", name);
            return null;
        }
    }

    /** Collects the body and stops, cancelling the exchange, at {@code limit} bytes. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {

        private final int limit;
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream collected = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        LimitedBody(int limit) {
            this.limit = limit;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (collected.size() + buffer.remaining() > limit) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyTooLargeException());
                    return;
                }
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                collected.write(bytes, 0, bytes.length);
            }
        }

        @Override
        public void onError(Throwable throwable) {
            result.completeExceptionally(throwable);
        }

        @Override
        public void onComplete() {
            result.complete(collected.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }

    private static final class BodyTooLargeException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        BodyTooLargeException() {
            super("answer body too large", null, false, false);
        }
    }
}
