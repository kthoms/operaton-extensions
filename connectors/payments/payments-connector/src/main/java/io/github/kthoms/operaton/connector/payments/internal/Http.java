/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsApiException;
import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the HTTP calls of one connection with the configured timeouts, the bounded retry of throttled and failed
 * attempts and the response size cap. Adapted from the transport of {@code connectors/open-banking}, itself modelled
 * on the client of {@code connectors/stripe} (explicit timeouts, bounded retry, capped body); self-contained
 * extensions share no code. Not API.
 *
 * <p>What is retried: HTTP 429, 500, 502, 503, 504 and I/O failures. Every request of this connector is safe to
 * repeat: a read, a token request, a verification question, or a write that carries an idempotency key, which the
 * provider answers with the first result. The wait is the provider's {@code Retry-After}, else {@code retry-delay}
 * doubled per retry; a wait above {@code max-retry-wait} ends the retries, as does a wait that no longer fits {@code
 * max-call-duration} or the operation's deadline. Redirects are never followed. {@link #withoutRetries()} gives a
 * transport that never retries.
 *
 * <p>Thread-safe: the {@link HttpClient} is, and this class holds no other mutable state.
 */
public final class Http {

    private static final Logger LOG = LoggerFactory.getLogger(Http.class);
    private static final String USER_AGENT = "operaton-extensions-payments-connector";

    /**
     * One request.
     *
     * @param method {@code GET}, {@code POST} or {@code DELETE}
     * @param uri the complete URI
     * @param headers the headers to send besides {@code Accept} and {@code User-Agent}; may carry a token
     * @param body the body, {@code null} for none
     * @param contentType the content type of the body
     * @param acceptedStatuses statuses besides 2xx that are returned as a reply instead of failing the call
     * @param effect whether the request carries out something a repeat would repeat (a payment, a capture, a
     *     refund): a 2xx answer to it whose body cannot be read is then logged at WARN and returned as an empty
     *     reply instead of failing the call (ERR-9)
     */
    public record Request(
            String method,
            URI uri,
            Map<String, String> headers,
            String body,
            String contentType,
            Set<Integer> acceptedStatuses,
            boolean effect) {

        /**
         * Method, scheme, host, port and path, the header names and the body length only: headers carry tokens, the
         * query and body of a token call carry secrets and codes.
         */
        @Override
        public String toString() {
            String where = uri == null
                    ? null
                    : uri.getScheme() + "://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                            + uri.getRawPath();
            return "Request[" + method + " " + where + ", headers=" + (headers == null ? "[]" : headers.keySet())
                    + ", body=" + (body == null ? "none" : "(" + body.length() + " characters)") + "]";
        }
    }

    /**
     * A usable answer.
     *
     * @param status the HTTP status
     * @param body the JSON object of the answer, empty for an empty body
     */
    public record Reply(int status, Map<String, Object> body) {

        /** The status and the body's keys only: a token call's body holds the access and refresh tokens. */
        @Override
        public String toString() {
            return "Reply[status=" + status + ", body keys=" + (body == null ? "[]" : body.keySet()) + "]";
        }
    }

    private final String connection;
    private final PaymentsConfig config;
    private final Sleeper sleeper;
    private final HttpClient http;
    private final boolean retrying;

    public Http(String connection, PaymentsConfig config, Sleeper sleeper) {
        this.connection = connection;
        this.config = config;
        this.sleeper = sleeper;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(config.getConnectTimeout())
                .build();
        this.retrying = true;
    }

    private Http(Http origin, boolean retrying) {
        this.connection = origin.connection;
        this.config = origin.config;
        this.sleeper = origin.sleeper;
        this.http = origin.http;
        this.retrying = retrying;
    }

    /**
     * This transport without its internal retries: every failed attempt fails the call at once. For a caller whose
     * own caller retries (a provider that repeats a notification until it is acknowledged), so that one anonymous
     * request can never become several calls to the provider.
     */
    public Http withoutRetries() {
        return new Http(this, false);
    }

    /** A form-encoded body. */
    public static String form(List<Map.Entry<String, String>> fields) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : fields) {
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return out.toString();
    }

    /** A URL-encoded component. */
    public static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * A URL-encoded path segment. A value of dots only ({@code .}, {@code ..}) is refused: URL encoding keeps dots,
     * so it would move the request to another path with the same token. This covers ids that come from the provider
     * (an agreement or account id in an answer) as well as the parameters.
     *
     * @param operation names the operation in the message
     */
    public static String segment(String operation, String value) {
        if (value.isEmpty() || value.chars().allMatch(c -> c == '.')) {
            throw new PaymentsException(operation + ": an id of a request path is empty or consists of dots only");
        }
        return encode(value);
    }

    /**
     * Sends a request.
     *
     * @param operation names the operation in messages, for example {@code payments-accounts-list}
     * @param deadline when the whole operation must be done
     * @throws PaymentsApiException when the provider answers with a failure status
     * @throws PaymentsException when no usable answer arrives
     */
    public Reply send(String operation, Request request, Deadline deadline) {
        String description = operation + " on connection '" + connection + "'";
        long start = System.nanoTime();
        Duration slept = Duration.ZERO;
        int retries = 0;
        while (true) {
            Duration remaining = deadline.remaining();
            if (remaining.isZero()) {
                throw new PaymentsException("Cannot call the provider for " + description + ": max-operation-duration "
                        + config.getMaxOperationDuration() + " is used up");
            }
            Duration maxCall = min(config.getMaxCallDuration(), remaining);
            Duration attemptTimeout = min(config.getRequestTimeout(), remaining);
            Raw raw = null;
            PaymentsException failure = null;
            try {
                raw = attempt(description, request, attemptTimeout);
            } catch (TransportException e) {
                failure = new PaymentsException(
                        "Cannot call the provider for " + description + ": "
                                + e.getCause().getClass().getSimpleName()
                                + " (check the network and the timeouts)",
                        e.getCause());
            }
            if (raw != null && (raw.successful() || request.acceptedStatuses().contains(raw.status()))) {
                return reply(description, raw, request.effect() && raw.successful());
            }
            if (raw != null && raw.status() != 429 && !serverFailure(raw.status())) {
                throw apiFailure(description, raw);
            }
            Duration requested = raw == null ? null : retryAfter(raw.headers());
            Duration wait =
                    requested != null ? requested : config.getRetryDelay().multipliedBy(1L << Math.min(retries, 20));
            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            if (slept.compareTo(elapsed) > 0) {
                elapsed = slept; // a sleeper that does not really sleep (tests) still counts
            }
            boolean overBudget = elapsed.plus(wait).plus(attemptTimeout).compareTo(maxCall) > 0;
            if (!retrying
                    || retries >= config.getMaxRetries()
                    || wait.compareTo(config.getMaxRetryWait()) > 0
                    || overBudget) {
                if (retrying
                        && overBudget
                        && retries < config.getMaxRetries()
                        && wait.compareTo(config.getMaxRetryWait()) <= 0) {
                    LOG.warn(
                            "The provider answered {} for {}; not retrying: another attempt after {} could pass"
                                    + " the call budget {}",
                            raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                            description,
                            wait,
                            maxCall);
                }
                if (raw != null) {
                    throw apiFailure(description, raw);
                }
                throw failure;
            }
            retries++;
            LOG.warn(
                    "The provider answered {} for {}; retry {}/{} after {}",
                    raw == null ? "with an I/O failure" : "HTTP " + raw.status(),
                    description,
                    retries,
                    config.getMaxRetries(),
                    wait);
            slept = slept.plus(wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PaymentsException("Interrupted while waiting to retry " + description, e);
            }
        }
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static boolean serverFailure(int status) {
        return status == 500 || status == 502 || status == 503 || status == 504;
    }

    private Reply reply(String description, Raw raw, boolean confirmed) {
        if (raw.oversize()) {
            LOG.warn(
                    "The provider confirmed {} with HTTP {}, but the body is larger than the allowed {} bytes; the"
                            + " result is left empty and the call is not repeated",
                    description,
                    raw.status(),
                    config.getMaxResponseBytes());
            return new Reply(raw.status(), Map.of());
        }
        if (raw.body().length == 0) {
            return new Reply(raw.status(), Map.of());
        }
        String json = new String(raw.body(), StandardCharsets.UTF_8);
        try {
            Object parsed = Json.read(json);
            if (parsed instanceof Map<?, ?>) {
                return new Reply(raw.status(), Json.readObject(json));
            }
            throw new PaymentsException("the top-level value is not an object");
        } catch (PaymentsException e) {
            if (confirmed) {
                LOG.warn(
                        "The provider confirmed {} with HTTP {}, but the body is no JSON object ({}); the result is"
                                + " left empty and the call is not repeated",
                        description,
                        raw.status(),
                        e.getMessage());
                return new Reply(raw.status(), Map.of());
            }
            throw new PaymentsException(
                    "The provider answered HTTP " + raw.status() + " for " + description
                            + " with a body that is no JSON object (" + e.getMessage() + ")",
                    e);
        }
    }

    private PaymentsApiException apiFailure(String description, Raw raw) {
        String type = null;
        try {
            Object parsed = Json.read(new String(raw.body(), StandardCharsets.UTF_8));
            if (parsed instanceof Map<?, ?> map) {
                type = errorType(map);
            }
        } catch (PaymentsException notJson) {
            LOG.debug("The failure answer of {} is no JSON: {}", description, notJson.getMessage());
        }
        Duration requested = retryAfter(raw.headers());
        StringBuilder message = new StringBuilder("The provider rejected ")
                .append(description)
                .append(": HTTP ")
                .append(raw.status());
        if (type != null) {
            message.append(", type ").append(type);
        }
        if (requested != null) {
            message.append(", retry after ").append(requested);
        }
        return new PaymentsApiException(message.toString(), raw.status(), type, requested);
    }

    /**
     * The short identifier of a provider's error object: PayPal's first {@code details[].issue}, else {@code
     * errorCode} and {@code errorType} (Adyen), {@code type}, {@code error}, {@code code}, {@code name} (PayPal) or
     * {@code title} (Mollie, lower case with underscores). Only short identifiers are ever quoted.
     */
    private static String errorType(Map<?, ?> map) {
        if (map.get("details") instanceof List<?> details
                && !details.isEmpty()
                && details.get(0) instanceof Map<?, ?> first
                && first.get("issue") instanceof CharSequence issue) {
            String code = Codes.identifier(issue.toString());
            if (code != null) {
                return code;
            }
        }
        for (String key : new String[] {"errorCode", "errorType", "type", "error", "code", "name", "title"}) {
            if (map.get(key) instanceof CharSequence text) {
                String value = key.equals("title")
                        ? text.toString().toLowerCase(java.util.Locale.ROOT).replace(' ', '_')
                        : text.toString();
                String code = Codes.identifier(value);
                if (code != null) {
                    return code;
                }
            }
        }
        return null;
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

    /** An HTTP answer with the body read completely (never above the cap). */
    private record Raw(int status, HttpHeaders headers, byte[] body, boolean oversize) {
        boolean successful() {
            return status >= 200 && status <= 299;
        }
    }

    private Raw attempt(String description, Request request, Duration timeout) throws TransportException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri())
                .timeout(timeout)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json");
        request.headers().forEach(builder::header);
        if (request.method().equals("POST")) {
            builder.header("Content-Type", request.contentType())
                    .POST(HttpRequest.BodyPublishers.ofString(request.body(), StandardCharsets.UTF_8));
        } else if (request.method().equals("GET")) {
            builder.GET();
        } else if (request.method().equals("DELETE")) {
            builder.DELETE();
        } else {
            throw new IllegalArgumentException("unsupported HTTP method " + request.method());
        }
        long max = config.getMaxResponseBytes();
        try {
            HttpResponse<byte[]> response =
                    awaitWithin(http.sendAsync(builder.build(), info -> new CappedBody((int) max + 1)), timeout);
            byte[] body = response.body();
            if (body.length > max) {
                if (request.effect() && response.statusCode() >= 200 && response.statusCode() <= 299) {
                    return new Raw(response.statusCode(), response.headers(), new byte[0], true);
                }
                throw new PaymentsException(
                        "The response of " + description + " is larger than the allowed " + max + " bytes");
            }
            return new Raw(response.statusCode(), response.headers(), body, false);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PaymentsException("Interrupted while calling " + description, e);
        } catch (IOException e) {
            throw new TransportException(e);
        }
    }

    /** An I/O failure of one attempt. */
    private static final class TransportException extends Exception {
        private static final long serialVersionUID = 1L;

        TransportException(IOException cause) {
            super(cause);
        }
    }

    /**
     * Waits for {@code exchange} for at most {@code deadline}, the whole answer, body included:
     * {@code HttpRequest.Builder.timeout} alone only bounds the wait for the response headers, so a server that
     * sends them and then stalls the body would block the calling thread forever. A completed exchange wins over
     * the deadline: {@link CompletableFuture#cancel} succeeds only on a future that is not complete yet.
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
            try {
                return exchange.get();
            } catch (ExecutionException lost) {
                throw failure(lost);
            }
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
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
