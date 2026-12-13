/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The PagerDuty Events API v2 calls of one configured service: {@code trigger}, {@code
 * acknowledge} and {@code resolve} on {@code /v2/enqueue}, and {@code change} on {@code
 * /v2/change/enqueue}. {@code 429} and {@code 5xx} are retried within the configured bounds and
 * reported as {@link PagerDutyErrorKind#RETRYABLE}; {@code 400} and the other client errors are
 * {@link PagerDutyErrorKind#NON_RETRYABLE}; a redirect is not followed. Thread-safe: the {@link
 * HttpClient} is.
 *
 * <p><b>An accepted event is never a failure.</b> The Events API answers {@code 202} for an accepted
 * event, and only {@code 202} is success ({@code 200}, {@code 201} and {@code 204} fail). A job
 * retry would send the event again and change events are not deduplicated, so once the {@code 202}
 * status line has arrived the call succeeds even when the answer cannot be used: an empty body, a body
 * that is not a JSON object, one over {@value #MAX_ANSWER_BYTES} bytes, or a body that stalls or breaks
 * after the status line. It then logs a WARN and returns {@code status} {@code success} and the
 * {@code dedupKey} that was sent ({@code trigger}, {@code acknowledge}, {@code resolve}; none for
 * {@code change}), without a {@code message}. Any other answer over the limit fails, naming the
 * operation and the limit. The whole exchange, body included, ends by the earlier of {@code
 * request-timeout} and {@code max-call-duration} (mirrors connectors/notion NotionHttp.awaitWithin).
 */
public final class PagerDutyClient {

    private static final Logger LOG = LoggerFactory.getLogger(PagerDutyClient.class);

    static final String ENQUEUE_PATH = "/v2/enqueue";
    static final String CHANGE_PATH = "/v2/change/enqueue";

    private static final Set<String> SEVERITIES = Set.of("critical", "error", "warning", "info");
    private static final Set<String> TRIGGER_PARAMETERS = Set.of(
            "operation", "summary", "source", "severity", "dedupKey", "customDetails", "component", "group", "class");
    private static final Set<String> DEDUP_PARAMETERS = Set.of("operation", "dedupKey");
    private static final Set<String> CHANGE_PARAMETERS = Set.of("operation", "summary", "source", "customDetails");

    /** The status of an accepted event; the Events API answers nothing else on success. */
    static final int STATUS_ACCEPTED = 202;

    private static final int STATUS_TOO_MANY_REQUESTS = 429;
    private static final int STATUS_SERVER_ERROR = 500;

    /**
     * The most bytes of an answer that are read. An Events API answer is a few hundred bytes; a
     * larger one is not PagerDuty's and is never buffered.
     */
    static final int MAX_ANSWER_BYTES = 64 * 1024;

    /**
     * A {@code Retry-After} of up to this many digits always fits a {@code long}
     * ({@code Long.MAX_VALUE} has 19 digits); a longer one is taken as the longest possible wait,
     * which then exceeds {@code max-retry-wait}.
     */
    private static final int MAX_LONG_SAFE_DIGITS = 18;

    /**
     * The most digits of a {@code Retry-After} that are recognised as a number of seconds; a longer
     * digit string is not a delay and is handled like any other unparseable value. It bounds the
     * regular expression's input.
     */
    private static final int MAX_DELAY_DIGITS = 40;

    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1," + MAX_DELAY_DIGITS + "}");
    private static final Duration MAX_WAIT = Duration.ofSeconds(Long.MAX_VALUE);
    /** The shortest time left that is worth another attempt. */
    private static final Duration MIN_ATTEMPT = Duration.ofMillis(1);
    /** The most characters of PagerDuty's own message that an exception message repeats. */
    private static final int MAX_API_MESSAGE = 200;

    private final PagerDutyConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient http;

    PagerDutyClient(PagerDutyConfig config, Sleeper sleeper) {
        this(config, sleeper, Clock.systemUTC());
    }

    PagerDutyClient(PagerDutyConfig config, Sleeper sleeper, Clock clock) {
        this.config = config;
        this.sleeper = sleeper;
        this.clock = clock;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** The {@code string-variable-limit}: the longest text the delegate stores as a plain string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Runs one operation.
     *
     * @param parameters the call parameters, documented in the README
     * @param defaultDedupKey the dedup key used when the call names none (the process instance id);
     *     may be {@code null} when no process instance is available
     * @return the response parameters: {@code status}, {@code message} and {@code dedupKey}
     */
    public Map<String, Object> execute(Map<String, Object> parameters, String defaultDedupKey) {
        Object operationValue = parameters.get("operation");
        if (operationValue == null || operationValue.toString().isBlank()) {
            throw new PagerDutyException(
                    "pagerduty: parameter 'operation' is required: trigger, acknowledge," + " resolve or change");
        }
        String operation = operationValue.toString().trim();
        return switch (operation) {
            case "trigger" -> trigger(parameters, defaultDedupKey);
            case "acknowledge" -> dedupOperation(parameters, "acknowledge");
            case "resolve" -> dedupOperation(parameters, "resolve");
            case "change" -> change(parameters);
            default ->
                throw new PagerDutyException("pagerduty: unknown operation '" + operation
                        + "'; known operations: trigger, acknowledge, resolve, change");
        };
    }

    private Map<String, Object> trigger(Map<String, Object> parameters, String defaultDedupKey) {
        Params params = new Params(parameters, "trigger");
        params.requireKnown(TRIGGER_PARAMETERS);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", params.required("summary"));
        payload.put("source", params.required("source"));
        payload.put("severity", severity(params.required("severity")));
        putIfPresent(payload, "component", params.string("component"));
        putIfPresent(payload, "group", params.string("group"));
        putIfPresent(payload, "class", params.string("class"));
        putIfPresent(payload, "custom_details", params.map("customDetails"));
        String dedupKey = params.string("dedupKey");
        if (dedupKey == null) {
            dedupKey = defaultDedupKey;
        }
        if (dedupKey == null) {
            throw new PagerDutyException("trigger: parameter 'dedupKey' is required when the call runs outside a"
                    + " process instance (it defaults to the process instance id inside one)");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("routing_key", config.getRoutingKey());
        body.put("event_action", "trigger");
        body.put("dedup_key", dedupKey);
        body.put("payload", payload);
        return enqueue(ENQUEUE_PATH, "trigger", body, dedupKey);
    }

    private Map<String, Object> dedupOperation(Map<String, Object> parameters, String action) {
        Params params = new Params(parameters, action);
        params.requireKnown(DEDUP_PARAMETERS);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("routing_key", config.getRoutingKey());
        body.put("event_action", action);
        String dedupKey = params.required("dedupKey");
        body.put("dedup_key", dedupKey);
        return enqueue(ENQUEUE_PATH, action, body, dedupKey);
    }

    private Map<String, Object> change(Map<String, Object> parameters) {
        Params params = new Params(parameters, "change");
        params.requireKnown(CHANGE_PARAMETERS);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("summary", params.required("summary"));
        payload.put("source", params.required("source"));
        putIfPresent(payload, "custom_details", params.map("customDetails"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("routing_key", config.getRoutingKey());
        body.put("payload", payload);
        return enqueue(CHANGE_PATH, "change", body, null);
    }

    private static String severity(String severity) {
        String normalized = severity.toLowerCase(Locale.ROOT);
        if (!SEVERITIES.contains(normalized)) {
            throw new PagerDutyException("trigger: parameter 'severity' must be one of "
                    + new java.util.TreeSet<>(SEVERITIES) + ", was invalid");
        }
        return normalized;
    }

    private static void putIfPresent(Map<String, Object> map, String key, Object value) {
        if (value != null) {
            map.put(key, value);
        }
    }

    private Map<String, Object> enqueue(String path, String label, Map<String, Object> body, String sentDedupKey) {
        String json = Json.write(body);
        Instant deadline = clock.instant().plus(config.getMaxCallDuration());
        int attempt = 0;
        while (true) {
            Answer answer = call(path, label, json, deadline);
            int status = answer.status();
            if (status == STATUS_ACCEPTED) {
                return accepted(label, answer, sentDedupKey);
            }
            if (answer.problem() != null) {
                throw new PagerDutyApiException(
                        "PagerDuty " + label + " failed with HTTP " + status + ": the answer " + answer.problem(),
                        status,
                        PagerDutyErrorKind.NON_RETRYABLE);
            }
            PagerDutyErrorKind kind = status == STATUS_TOO_MANY_REQUESTS || status >= STATUS_SERVER_ERROR
                    ? PagerDutyErrorKind.RETRYABLE
                    : PagerDutyErrorKind.NON_RETRYABLE;
            String failure = "PagerDuty " + label + " failed with HTTP " + status + ": " + apiMessage(answer.body());
            if (kind == PagerDutyErrorKind.NON_RETRYABLE) {
                String hint = status >= 200 && status < 300
                        ? " (the Events API answers " + STATUS_ACCEPTED + " for an accepted event; not retried)"
                        : " (not retryable)";
                throw new PagerDutyApiException(failure + hint, status, kind);
            }
            Duration requested = retryAfter(answer.headers(), clock);
            Duration wait = requested != null ? requested : backoff(attempt + 1);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new PagerDutyApiException(
                        failure + " (retryable; the service asks to wait " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait() + ")",
                        status,
                        kind);
            }
            if (attempt >= config.getMaxRetries()) {
                throw new PagerDutyApiException(failure + " (retryable)", status, kind);
            }
            attempt++;
            if (clock.instant().plus(wait).isAfter(deadline)) {
                throw new PagerDutyApiException(
                        failure + " (retryable; waiting " + wait + " to retry would exceed max-call-duration "
                                + config.getMaxCallDuration() + ", the operation runs inside the engine transaction"
                                + " and must end before the job lock expires)",
                        status,
                        kind);
            }
            LOG.warn(
                    "PagerDuty {} answered HTTP {}; retry {} of {} in {}",
                    label,
                    status,
                    attempt,
                    config.getMaxRetries(),
                    wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new PagerDutyException("PagerDuty " + label + " was interrupted while waiting to retry", e);
            }
        }
    }

    /** One finished exchange: {@code body} is {@code null} when it is unusable, {@code problem} says why. */
    private record Answer(int status, HttpHeaders headers, String body, String problem) {}

    private static final HttpHeaders NO_HEADERS = HttpHeaders.of(Map.of(), (name, value) -> true);

    private Answer call(String path, String label, String json, Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(MIN_ATTEMPT) < 0) {
            throw new PagerDutyException("PagerDuty " + label + ": the operation would take longer than"
                    + " max-call-duration " + config.getMaxCallDuration() + " (it runs inside the engine transaction"
                    + " and must end before the job lock expires)");
        }
        Duration timeout = left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
        HttpRequest request = HttpRequest.newBuilder(URI.create(config.getBaseUrl() + path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        // the status line, recorded when it arrives: an event the service accepted is success even when
        // the rest of the exchange fails (a retry would send it again)
        AtomicInteger statusSeen = new AtomicInteger(-1);
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(request, info -> {
            statusSeen.set(info.statusCode());
            long announced = info.headers().firstValueAsLong("Content-Length").orElse(-1);
            // an announced size above the limit is refused below without reading the body
            return new CappedBody(announced > MAX_ANSWER_BYTES ? 1 : MAX_ANSWER_BYTES + 1);
        });
        try {
            return toAnswer(exchange.get(timeout.toNanos(), TimeUnit.NANOSECONDS));
        } catch (TimeoutException e) {
            // cancel() is false when the answer completed in the meantime: then it is used, never discarded
            if (exchange.cancel(true)) {
                return interrupted(label, statusSeen.get(), timeout, null);
            }
            return outcome(label, exchange, statusSeen, timeout);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new PagerDutyException("PagerDuty " + label + " was interrupted", e);
        } catch (ExecutionException e) {
            return failed(label, statusSeen.get(), timeout, e.getCause());
        }
    }

    private Answer outcome(
            String label, CompletableFuture<HttpResponse<byte[]>> done, AtomicInteger statusSeen, Duration timeout) {
        try {
            return toAnswer(done.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PagerDutyException("PagerDuty " + label + " was interrupted", e);
        } catch (ExecutionException e) {
            return failed(label, statusSeen.get(), timeout, e.getCause());
        }
    }

    private Answer failed(String label, int status, Duration timeout, Throwable cause) {
        if (cause instanceof Error error) {
            throw error;
        }
        return interrupted(label, status, timeout, cause);
    }

    /**
     * The exchange ended without a complete answer. After a {@code 202} status line that is still an
     * accepted event; otherwise it is a failure naming the operation and the bounds.
     */
    private Answer interrupted(String label, int status, Duration timeout, Throwable cause) {
        String reason = cause == null || cause instanceof HttpTimeoutException
                ? "no complete answer within " + timeout.toMillis() + " ms (request-timeout "
                        + config.getRequestTimeout() + ", max-call-duration " + config.getMaxCallDuration() + ")"
                : "the exchange failed: " + cause.getClass().getSimpleName();
        if (status == STATUS_ACCEPTED) {
            return new Answer(STATUS_ACCEPTED, NO_HEADERS, null, reason);
        }
        if (cause == null || cause instanceof HttpTimeoutException) {
            throw new PagerDutyException("PagerDuty " + label + " timed out: " + reason, cause);
        }
        throw new PagerDutyException(
                "PagerDuty " + label + " could not be sent to " + config.getBaseUrl() + ": "
                        + cause.getClass().getSimpleName(),
                cause);
    }

    private static Answer toAnswer(HttpResponse<byte[]> response) {
        long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
        byte[] bytes = response.body();
        if (declared > MAX_ANSWER_BYTES || bytes.length > MAX_ANSWER_BYTES) {
            return new Answer(
                    response.statusCode(),
                    response.headers(),
                    null,
                    "is larger than the allowed " + MAX_ANSWER_BYTES + " bytes");
        }
        return new Answer(response.statusCode(), response.headers(), new String(bytes, StandardCharsets.UTF_8), null);
    }

    /** The result of an accepted event, usable or not. */
    private static Map<String, Object> accepted(String label, Answer answer, String sentDedupKey) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> parsed = null;
        String unreadable = answer.problem();
        if (unreadable == null) {
            if (answer.body().isBlank()) {
                unreadable = "the answer is empty";
            } else {
                try {
                    parsed = Json.readObject(answer.body());
                } catch (PagerDutyException e) {
                    unreadable = "the answer is not a JSON object (" + e.getMessage() + ")";
                }
            }
        }
        if (parsed == null) {
            LOG.warn(
                    "PagerDuty {} accepted the event (HTTP 202) but its answer was not readable: {}",
                    label,
                    unreadable);
            result.put("status", "success");
            if (sentDedupKey != null) {
                result.put("dedupKey", sentDedupKey);
            }
            return result;
        }
        copy(parsed, "status", result, "status");
        copy(parsed, "message", result, "message");
        copy(parsed, "dedup_key", result, "dedupKey");
        return result;
    }

    /** The bounded exponential backoff: {@code retry-delay * 2^(attempt-1)}, at most {@code max-retry-wait}. */
    Duration backoff(int attempt) {
        long baseMillis = config.getRetryDelay().toMillis();
        long maxMillis = config.getMaxRetryWait().toMillis();
        int shift = attempt - 1;
        // baseMillis << shift overflows exactly when baseMillis > Long.MAX_VALUE >> shift
        long exponential = shift >= 63 || baseMillis > (Long.MAX_VALUE >> shift) ? Long.MAX_VALUE : baseMillis << shift;
        return Duration.ofMillis(Math.min(exponential, maxMillis));
    }

    /** The wait the service asked for with {@code Retry-After} (seconds or an HTTP-date), or {@code null}. */
    private static Duration retryAfter(HttpHeaders headers, Clock clock) {
        return headers.firstValue("Retry-After").map(v -> parseWait(v, clock)).orElse(null);
    }

    private static Duration parseWait(String value, Clock clock) {
        String text = value.trim();
        if (DELAY_SECONDS.matcher(text).matches()) {
            return text.length() > MAX_LONG_SAFE_DIGITS ? MAX_WAIT : Duration.ofSeconds(Long.parseLong(text));
        }
        try {
            Duration until = Duration.between(
                    ZonedDateTime.now(clock), ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME));
            return until.isNegative() ? Duration.ZERO : until;
        } catch (DateTimeParseException notDate) {
            LOG.warn("Ignoring the unparseable Retry-After header of the PagerDuty answer");
            return null;
        }
    }

    private static void copy(Map<String, Object> from, String fromKey, Map<String, Object> to, String toKey) {
        Object value = from.get(fromKey);
        if (value != null) {
            to.put(toKey, text(value));
        }
    }

    /** Text of an answer value: a string as is, an object or array as JSON, any other scalar by its text. */
    private static String text(Object value) {
        if (value instanceof String string) {
            return string;
        }
        if (value instanceof Map || value instanceof List) {
            return Json.write(value);
        }
        return String.valueOf(value);
    }

    /**
     * PagerDuty's own {@code message} and {@code errors} of an error answer, control characters
     * replaced by a space and cut to {@value #MAX_API_MESSAGE} characters.
     */
    private static String apiMessage(String body) {
        if (body == null || body.isBlank()) {
            return "no readable message";
        }
        Map<String, Object> answer;
        try {
            answer = Json.readObject(body);
        } catch (PagerDutyException e) {
            LOG.debug(
                    "The PagerDuty error answer is not a readable JSON object: {}",
                    e.getClass().getSimpleName());
            return "no readable message";
        }
        List<String> parts = new ArrayList<>();
        Object message = answer.get("message");
        if (message != null) {
            parts.add(text(message));
        }
        if (answer.get("errors") instanceof List<?> errors) {
            for (Object error : errors) {
                if (error != null) {
                    parts.add(text(error));
                }
            }
        }
        if (parts.isEmpty()) {
            return "no message";
        }
        StringBuilder joined = new StringBuilder(String.join("; ", parts));
        for (int i = 0; i < joined.length(); i++) {
            char c = joined.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                joined.setCharAt(i, ' ');
            }
        }
        return joined.length() > MAX_API_MESSAGE ? joined.substring(0, MAX_API_MESSAGE) + "..." : joined.toString();
    }

    /** Collects the first {@code keep} bytes of a body, then cancels the rest of it (as notion's NotionHttp). */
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
