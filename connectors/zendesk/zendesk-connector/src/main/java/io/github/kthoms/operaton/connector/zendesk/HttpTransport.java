/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import io.github.kthoms.operaton.connector.zendesk.internal.Codes;
import io.github.kthoms.operaton.connector.zendesk.internal.Json;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP calls of one Zendesk instance: authentication, timeouts, the bounded retry on HTTP 429
 * and error messages that carry no credentials and no ticket data. Thread-safe: the {@link
 * HttpClient} is, and this class holds no other mutable state.
 */
final class HttpTransport {

    private static final Logger LOG = LoggerFactory.getLogger(HttpTransport.class);
    private static final int MAX_BODY_BYTES = 8 * 1024 * 1024;
    private static final Pattern SECONDS = Pattern.compile("[0-9]{1,9}(\\.[0-9]{1,6})?");

    private final String name;
    private final ZendeskInstanceConfig config;
    private final String authorization;
    private final Sleeper sleeper;
    private final HttpClient client;

    HttpTransport(String name, ZendeskInstanceConfig config, Sleeper sleeper) {
        this.name = name;
        this.config = config;
        this.sleeper = sleeper;
        this.authorization = config.getOauthAccessToken() != null
                ? "Bearer " + config.getOauthAccessToken()
                // Zendesk's API token authentication: the user name is "<email>/token", the password the token
                : "Basic "
                        + Base64.getEncoder()
                                .encodeToString((config.getEmail() + "/token:" + config.getApiToken())
                                        .getBytes(StandardCharsets.UTF_8));
        // never follow a redirect: it would carry the credentials to wherever the answer points
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout())
                .build();
    }

    /**
     * @param deadlineNanos the {@link System#nanoTime()} at which the operation this call belongs to
     *     must be over; neither an attempt nor a wait for a retry may go beyond it
     */
    ZendeskResult execute(String method, URI uri, String jsonBody, String resource, long deadlineNanos) {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(uri).header("Accept", "application/json").header("Authorization", authorization);
        if (jsonBody != null) {
            request.header("Content-Type", "application/json; charset=utf-8")
                    .method(method, HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        HttpRequest built = request.build();

        int retries = 0;
        while (true) {
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) {
                throw operationExpired(method, resource);
            }
            Response response = send(built, method, resource, remaining);
            if (response.status() == 429) {
                Duration requested = retryAfter(response.headers());
                Duration wait = requested != null ? requested : config.getRetryDelay();
                if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                    throw new ZendeskRateLimitedException(
                            describe(method, resource) + " is rate limited and asks to wait " + wait
                                    + ", more than max-retry-wait " + config.getMaxRetryWait(),
                            requested);
                }
                if (retries >= config.getMaxRetries()) {
                    throw new ZendeskRateLimitedException(
                            describe(method, resource) + " is still rate limited (HTTP 429) after " + retries + " "
                                    + (retries == 1 ? "retry" : "retries"),
                            requested);
                }
                long remainingAfter = deadlineNanos - System.nanoTime();
                if (wait.toNanos() >= remainingAfter) {
                    throw new ZendeskRateLimitedException(
                            describe(method, resource) + " is rate limited and asks to wait " + wait
                                    + ", which does not fit into the rest of the max-call-duration "
                                    + config.getMaxCallDuration(),
                            requested);
                }
                retries++;
                LOG.warn(
                        "{} answered HTTP 429; retry {}/{} after {}",
                        describe(method, resource),
                        retries,
                        config.getMaxRetries(),
                        wait);
                try {
                    sleeper.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ZendeskException("Interrupted while waiting to retry " + describe(method, resource), e);
                }
                continue;
            }
            if (response.status() < 200 || response.status() > 299) {
                throw failure(method, resource, response);
            }
            return new ZendeskResult(response.status(), response.body(), resource, name);
        }
    }

    /**
     * One exchange under a single deadline that covers connecting, the headers and the whole body
     * ({@link HttpRequest#timeout} alone stops at the headers): {@code request-timeout}, or what is
     * left of the operation's {@code max-call-duration} when that is less. On expiry the exchange is
     * cancelled.
     */
    private Response send(HttpRequest request, String method, String resource, long remainingNanos) {
        long requestNanos = config.getRequestTimeout().toNanos();
        boolean operationLimited = remainingNanos < requestNanos;
        long limitNanos = Math.min(requestNanos, remainingNanos);
        CompletableFuture<HttpResponse<byte[]>> exchange =
                client.sendAsync(request, responseInfo -> new LimitedBody(MAX_BODY_BYTES));
        try {
            HttpResponse<byte[]> response = exchange.get(limitNanos, TimeUnit.NANOSECONDS);
            return new Response(
                    response.statusCode(), response.headers(), new String(response.body(), StandardCharsets.UTF_8));
        } catch (TimeoutException e) {
            exchange.cancel(true);
            if (operationLimited) {
                throw new ZendeskException(
                        describe(method, resource) + " did not complete within the max-call-duration "
                                + config.getMaxCallDuration() + " of the operation it belongs to",
                        e);
            }
            throw new ZendeskException(
                    describe(method, resource) + " did not complete within request-timeout "
                            + config.getRequestTimeout() + " (answer headers and body included)",
                    e);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new ZendeskException("Interrupted while calling " + describe(method, resource), e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BodyTooLargeException) {
                throw new ZendeskException(
                        describe(method, resource) + " answered with more than " + MAX_BODY_BYTES
                                + " bytes; narrow the request (fewer fields or results)",
                        cause);
            }
            if (cause instanceof IOException) {
                throw new ZendeskException(
                        "Cannot call " + describe(method, resource) + ": "
                                + cause.getClass().getSimpleName()
                                + " (check the base URL, the network and the timeouts)",
                        cause);
            }
            throw new ZendeskException(
                    "Calling " + describe(method, resource) + " failed unexpectedly: "
                            + (cause == null ? e : cause).getClass().getSimpleName(),
                    cause == null ? e : cause);
        }
    }

    private ZendeskException operationExpired(String method, String resource) {
        return new ZendeskException(describe(method, resource) + " was not started: the max-call-duration "
                + config.getMaxCallDuration() + " of the operation it belongs to has expired");
    }

    /** Collects the body up to a limit and then fails instead of truncating. */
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

    private ZendeskApiException failure(String method, String resource, Response response) {
        Map<String, Object> answer = errorAnswer(response.body());
        List<String> rejected = rejectedFields(answer);
        String code = answer.get("error") instanceof String text ? Codes.identifier(text) : null;
        String message = describe(method, resource) + " failed with HTTP " + response.status()
                + (code == null ? "" : " (error: " + code + ")")
                + (rejected.isEmpty() ? "" : " (rejected fields: " + String.join(", ", rejected) + ")");
        return new ZendeskApiException(message, response.status(), rejected, code, retryAfter(response.headers()));
    }

    /** The error answer as an object; empty when it has no body or is no JSON (a proxy's HTML page). */
    private static Map<String, Object> errorAnswer(String body) {
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        try {
            return Json.readObject(body);
        } catch (ZendeskException e) {
            // an error answer that is no JSON (a proxy's HTML page): the status code alone describes it
            LOG.debug("The error answer is not a JSON object: {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * The names of the fields in the {@code details} object of a Zendesk error answer. The messages are not
     * taken over: they can echo ticket data.
     */
    static List<String> rejectedFields(Map<String, Object> answer) {
        List<String> fields = new ArrayList<>();
        if (answer.get("details") instanceof Map<?, ?> details) {
            for (Object key : details.keySet()) {
                String id = Codes.identifier(String.valueOf(key));
                if (id != null) {
                    fields.add(id);
                }
            }
        }
        return fields;
    }

    /** The wait Zendesk asked for ({@code Retry-After} in seconds or as HTTP date), or {@code null}. */
    static Duration retryAfter(HttpHeaders headers) {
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
                    ZonedDateTime.now(), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
            return until.isNegative() ? Duration.ZERO : until;
        } catch (DateTimeParseException notDate) {
            // neither seconds nor an HTTP date (NaN, 5d, 0x1p3, garbage): the configured retry-delay applies
            LOG.warn("Ignoring the unparseable Retry-After value");
            return null;
        }
    }

    /** A short description of the call: instance, method and the resource label (a ticket id at most), no path, query or data. */
    String describe(String method, String resource) {
        return "Zendesk instance '" + name + "': " + method + " " + resource;
    }

    private record Response(int status, HttpHeaders headers, String body) {}
}
