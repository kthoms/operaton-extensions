/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * The bounded HTTP exchange (status-line tracking, capped body, Retry-After, backoff) is copied from
 * connectors/pagerduty (PagerDutyClient.java) of this repository, which copied it from connectors/notion.
 */
package io.github.kthoms.operaton.connector.n8n;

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
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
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
 * The n8n calls of one configured instance: {@code trigger} posts to a named webhook of the
 * instance ({@code /webhook/<path>}, or {@code /webhook-test/<path>} for the test URL of the editor)
 * and {@code get-execution} reads {@code /api/v1/executions/{id}} of the public REST API. The host is
 * the configured base URL and the path comes from the named webhook configuration; a process variable
 * only picks a name.
 *
 * <p>{@code 429} and {@code 5xx} are retried within the configured bounds (a {@code Retry-After} is
 * honoured up to {@code max-retry-wait}) and reported as {@link N8nErrorKind#RETRYABLE}; {@code 4xx}
 * is {@link N8nErrorKind#NON_RETRYABLE}; a redirect is not followed. Thread-safe: the {@link
 * HttpClient} is.
 *
 * <p><b>A triggered workflow is never reported as failed.</b> Once a {@code 2xx} status line has arrived
 * for {@code trigger}, the call succeeds even when the answer cannot be used (empty, over {@value
 * #MAX_TRIGGER_ANSWER_BYTES} bytes, or broken after the status line): a job retry would trigger the
 * workflow again. Every trigger carries an {@code Idempotency-Key} header (and the same key in the body)
 * that is the same for every attempt of the same job, so the workflow can deduplicate on it.
 */
public final class N8nClient {

    private static final Logger LOG = LoggerFactory.getLogger(N8nClient.class);

    static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    static final String API_KEY_HEADER = "X-N8N-API-KEY";

    private static final Set<String> TRIGGER_PARAMETERS =
            Set.of("operation", "webhook", "test", "payload", "idempotencyKey", "includeResponse");
    private static final Set<String> EXECUTION_PARAMETERS = Set.of("operation", "executionId", "includeData");
    private static final Pattern EXECUTION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final int MAX_IDEMPOTENCY_KEY = 255;

    private static final int STATUS_TOO_MANY_REQUESTS = 429;
    private static final int STATUS_SERVER_ERROR = 500;

    /** The most bytes of a webhook answer that are read; a larger one is not the workflow's and is never buffered. */
    static final int MAX_TRIGGER_ANSWER_BYTES = 64 * 1024;

    /** The most bytes of an execution answer that are read (an execution with data can be large). */
    static final int MAX_EXECUTION_ANSWER_BYTES = 1024 * 1024;

    private static final int MAX_LONG_SAFE_DIGITS = 18;
    private static final int MAX_DELAY_DIGITS = 40;
    private static final Pattern DELAY_SECONDS = Pattern.compile("[0-9]{1," + MAX_DELAY_DIGITS + "}");
    private static final Duration MAX_WAIT = Duration.ofSeconds(Long.MAX_VALUE);
    private static final Duration MIN_ATTEMPT = Duration.ofMillis(1);
    /** The most characters of n8n's own message that an exception message repeats. */
    private static final int MAX_API_MESSAGE = 200;

    private final N8nConfig config;
    private final Sleeper sleeper;
    private final Clock clock;
    private final HttpClient http;

    N8nClient(N8nConfig config, Sleeper sleeper, Clock clock) {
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
     * @param job the process context of the call; {@link JobContext#NONE} outside a process instance
     * @return the response parameters
     */
    public Map<String, Object> execute(Map<String, Object> parameters, JobContext job) {
        Object operationValue = parameters.get("operation");
        if (operationValue == null || operationValue.toString().isBlank()) {
            throw new N8nException("n8n: parameter 'operation' is required: trigger or get-execution");
        }
        String operation = operationValue.toString().trim();
        return switch (operation) {
            case "trigger" -> trigger(parameters, job);
            case "get-execution" -> getExecution(parameters);
            default ->
                throw new N8nException(
                        "n8n: unknown operation '" + operation + "'; known operations: trigger, get-execution");
        };
    }

    private Map<String, Object> trigger(Map<String, Object> parameters, JobContext job) {
        Params params = new Params(parameters, "trigger");
        params.requireKnown(TRIGGER_PARAMETERS);
        String name = params.required("webhook");
        String path = config.getWebhooks().get(name);
        if (path == null) {
            throw new N8nException("trigger: webhook '" + name + "' is not configured; configured webhooks: "
                    + new TreeSet<>(config.getWebhooks().keySet()));
        }
        boolean test = params.bool("test", false);
        boolean includeResponse = params.bool("includeResponse", false);
        Map<String, Object> payload = params.map("payload");
        String key = params.string("idempotencyKey");
        if (key == null) {
            key = job.defaultIdempotencyKey();
        }
        if (key == null) {
            throw new N8nException("trigger: parameter 'idempotencyKey' is required when the call runs outside a"
                    + " process instance (inside one it is derived from the job, or from the process instance and activity"
                    + " instance ids)");
        }
        checkKey(key);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("idempotencyKey", key);
        if (job.processInstanceId() != null) {
            body.put("processInstanceId", job.processInstanceId());
        }
        if (job.businessKey() != null) {
            body.put("businessKey", job.businessKey());
        }
        body.put("data", payload == null ? new LinkedHashMap<>() : payload);
        String url = config.getBaseUrl() + (test ? "/webhook-test/" : "/webhook/") + path;
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/plain, */*")
                .header(IDEMPOTENCY_HEADER, key);
        if (config.getWebhookHeaderName() != null) {
            request.header(config.getWebhookHeaderName(), config.getWebhookHeaderValue());
        }
        String json = Json.write(body);
        Answer answer = send("trigger", request, HttpRequest.BodyPublishers.ofString(json), MAX_TRIGGER_ANSWER_BYTES);
        return triggered(name, key, answer, includeResponse);
    }

    private static void checkKey(String key) {
        if (key.length() > MAX_IDEMPOTENCY_KEY) {
            throw new N8nException(
                    "trigger: parameter 'idempotencyKey' must be at most " + MAX_IDEMPOTENCY_KEY + " characters");
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c < ' ' || c > '~') {
                throw new N8nException("trigger: parameter 'idempotencyKey' must be printable ASCII");
            }
        }
    }

    private Map<String, Object> getExecution(Map<String, Object> parameters) {
        Params params = new Params(parameters, "get-execution");
        params.requireKnown(EXECUTION_PARAMETERS);
        String id = params.required("executionId");
        if (!EXECUTION_ID.matcher(id).matches()) {
            throw new N8nException(
                    "get-execution: parameter 'executionId' must be 1 to 64 letters, digits, '-' or '_'");
        }
        boolean includeData = params.bool("includeData", false);
        if (config.getApiKey() == null) {
            throw new N8nException("get-execution: no api-key is configured (the n8n public API needs the X-N8N-API-KEY"
                    + " header; set operaton.extensions.connector.n8n.api-key)");
        }
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        URI.create(config.getBaseUrl() + "/api/v1/executions/" + id + "?includeData=" + includeData))
                .header("Accept", "application/json")
                .header(API_KEY_HEADER, config.getApiKey());
        Answer answer = send("get-execution", request, null, MAX_EXECUTION_ANSWER_BYTES);
        if (answer.problem() != null) {
            throw new N8nApiException(
                    "n8n get-execution failed with HTTP " + answer.status() + ": the answer " + answer.problem(),
                    answer.status(),
                    answer.tooLarge() ? N8nErrorKind.NON_RETRYABLE : N8nErrorKind.RETRYABLE);
        }
        Map<String, Object> parsed;
        try {
            parsed = Json.readObject(answer.body());
        } catch (N8nException e) {
            throw new N8nApiException(
                    "n8n get-execution answered HTTP " + answer.status() + " but the answer is not a JSON object ("
                            + e.getMessage() + ")",
                    answer.status(),
                    N8nErrorKind.NON_RETRYABLE,
                    e);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("statusCode", String.valueOf(answer.status()));
        copy(parsed, "id", result, "executionId");
        copy(parsed, "status", result, "executionStatus");
        copy(parsed, "finished", result, "finished");
        copy(parsed, "workflowId", result, "workflowId");
        copy(parsed, "mode", result, "mode");
        copy(parsed, "startedAt", result, "startedAt");
        copy(parsed, "stoppedAt", result, "stoppedAt");
        if (includeData) {
            copy(parsed, "data", result, "data");
        }
        return result;
    }

    /**
     * The result of an accepted trigger, usable or not. {@code executionId} is always present (null when the answer
     * names none, as n8n's default "Respond Immediately" answer {@code {"message":"Workflow was started"}}), and so is
     * {@code response} when {@code includeResponse} is set (null when the answer is empty or unusable): an output
     * mapping {@code ${executionId}} must resolve after n8n ran, or the job fails and its retry triggers the workflow
     * again.
     */
    private static Map<String, Object> triggered(
            String webhook, String idempotencyKey, Answer answer, boolean includeResponse) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("statusCode", String.valueOf(answer.status()));
        result.put("executionId", null);
        if (includeResponse) {
            result.put("response", null);
        }
        if (answer.problem() != null) {
            LOG.warn(
                    "n8n trigger of webhook '{}' (idempotency key {}) was accepted (HTTP {}) but its answer was not"
                            + " readable: {}; executionId and response stay unset",
                    webhook,
                    idempotencyKey,
                    answer.status(),
                    answer.problem());
            return result;
        }
        String text = answer.body();
        if (text.isBlank()) {
            return result;
        }
        if (includeResponse) {
            result.put("response", text);
        }
        try {
            Object executionId = Json.readObject(text).get("executionId");
            if (executionId != null) {
                String id = String.valueOf(executionId);
                if (EXECUTION_ID.matcher(id).matches()) {
                    result.put("executionId", id);
                } else {
                    LOG.warn(
                            "The executionId of the answer of n8n webhook '{}' (idempotency key {}) is not a valid"
                                    + " execution id and is ignored",
                            webhook,
                            idempotencyKey);
                }
            }
        } catch (N8nException notJson) {
            LOG.debug("The n8n webhook answer is not a JSON object; it is passed on as text only when asked");
        }
        return result;
    }

    /**
     * One call with the bounded retries. Returns the answer of a {@code 2xx}; every other status is an exception.
     *
     */
    private Answer send(String label, HttpRequest.Builder request, HttpRequest.BodyPublisher body, int maxAnswerBytes) {
        Instant deadline = clock.instant().plus(config.getMaxCallDuration());
        int attempt = 0;
        while (true) {
            Answer answer = call(label, request, body, maxAnswerBytes, deadline);
            int status = answer.status();
            if (status >= 200 && status < 300) {
                return answer;
            }
            N8nErrorKind kind = status == STATUS_TOO_MANY_REQUESTS || status >= STATUS_SERVER_ERROR
                    ? N8nErrorKind.RETRYABLE
                    : N8nErrorKind.NON_RETRYABLE;
            String failure = "n8n " + label + " failed with HTTP " + status + ": " + apiMessage(answer.body());
            if (kind == N8nErrorKind.NON_RETRYABLE) {
                throw new N8nApiException(failure + " (not retryable)", status, kind);
            }
            Duration requested = retryAfter(answer.headers(), clock);
            Duration wait = requested != null ? requested : backoff(attempt + 1);
            if (wait.compareTo(config.getMaxRetryWait()) > 0) {
                throw new N8nApiException(
                        failure + " (retryable; the service asks to wait " + wait + ", more than max-retry-wait "
                                + config.getMaxRetryWait() + ")",
                        status,
                        kind);
            }
            if (attempt >= config.getMaxRetries()) {
                throw new N8nApiException(failure + " (retryable)", status, kind);
            }
            attempt++;
            if (clock.instant().plus(wait).isAfter(deadline)) {
                throw new N8nApiException(
                        failure + " (retryable; waiting " + wait + " to retry would exceed max-call-duration "
                                + config.getMaxCallDuration() + ", the operation runs inside the engine transaction"
                                + " and must end before the job lock expires)",
                        status,
                        kind);
            }
            LOG.warn(
                    "n8n {} answered HTTP {}; retry {} of {} in {}",
                    label,
                    status,
                    attempt,
                    config.getMaxRetries(),
                    wait);
            try {
                sleeper.sleep(wait);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new N8nException("n8n " + label + " was interrupted while waiting to retry", e);
            }
        }
    }

    /**
     * One finished exchange: {@code body} is {@code null} when it is unusable, {@code problem} says why.
     */
    private record Answer(int status, HttpHeaders headers, String body, String problem, boolean tooLarge) {}

    private static final HttpHeaders NO_HEADERS = HttpHeaders.of(Map.of(), (name, value) -> true);

    private Answer call(
            String label,
            HttpRequest.Builder template,
            HttpRequest.BodyPublisher body,
            int maxAnswerBytes,
            Instant deadline) {
        Duration left = Duration.between(clock.instant(), deadline);
        if (left.compareTo(MIN_ATTEMPT) < 0) {
            throw new N8nException("n8n " + label + ": the operation would take longer than"
                    + " max-call-duration " + config.getMaxCallDuration() + " (it runs inside the engine transaction"
                    + " and must end before the job lock expires)");
        }
        Duration timeout = left.compareTo(config.getRequestTimeout()) < 0 ? left : config.getRequestTimeout();
        HttpRequest.Builder builder = template.copy().timeout(timeout);
        HttpRequest request = (body == null ? builder.GET() : builder.POST(body)).build();
        AtomicInteger statusSeen = new AtomicInteger(-1);
        CompletableFuture<HttpResponse<byte[]>> exchange = http.sendAsync(request, info -> {
            statusSeen.set(info.statusCode());
            long announced = info.headers().firstValueAsLong("Content-Length").orElse(-1);
            return new CappedBody(announced > maxAnswerBytes ? 1 : maxAnswerBytes + 1);
        });
        try {
            return toAnswer(exchange.get(timeout.toNanos(), TimeUnit.NANOSECONDS), maxAnswerBytes);
        } catch (TimeoutException e) {
            // cancel() is false when the answer completed in the meantime: then it is used, never discarded
            if (exchange.cancel(true)) {
                return interrupted(label, statusSeen.get(), timeout, null);
            }
            return outcome(label, exchange, statusSeen, timeout, maxAnswerBytes);
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new N8nException("n8n " + label + " was interrupted", e);
        } catch (ExecutionException e) {
            return failed(label, statusSeen.get(), timeout, e.getCause());
        }
    }

    private Answer outcome(
            String label,
            CompletableFuture<HttpResponse<byte[]>> done,
            AtomicInteger statusSeen,
            Duration timeout,
            int maxAnswerBytes) {
        try {
            return toAnswer(done.get(), maxAnswerBytes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new N8nException("n8n " + label + " was interrupted", e);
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
     * The exchange ended without a complete answer. After a {@code 2xx} status line the answer is
     * returned with the problem (the caller decides whether that fails); otherwise it is a failure naming the
     * operation and the bounds.
     */
    private Answer interrupted(String label, int status, Duration timeout, Throwable cause) {
        String reason = cause == null || cause instanceof HttpTimeoutException
                ? "no complete answer within " + timeout.toMillis() + " ms (request-timeout "
                        + config.getRequestTimeout() + ", max-call-duration " + config.getMaxCallDuration() + ")"
                : "the exchange failed: " + cause.getClass().getSimpleName();
        if (status >= 200 && status < 300) {
            return new Answer(status, NO_HEADERS, null, reason, false);
        }
        if (cause == null || cause instanceof HttpTimeoutException) {
            throw new N8nException("n8n " + label + " timed out: " + reason, cause);
        }
        throw new N8nException(
                "n8n " + label + " could not be sent to " + config.getBaseUrl() + ": "
                        + cause.getClass().getSimpleName(),
                cause);
    }

    private static Answer toAnswer(HttpResponse<byte[]> response, int maxAnswerBytes) {
        long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
        byte[] bytes = response.body();
        if (declared > maxAnswerBytes || bytes.length > maxAnswerBytes) {
            return new Answer(
                    response.statusCode(),
                    response.headers(),
                    null,
                    "is larger than the allowed " + maxAnswerBytes + " bytes",
                    true);
        }
        return new Answer(
                response.statusCode(), response.headers(), new String(bytes, StandardCharsets.UTF_8), null, false);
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
            LOG.warn("Ignoring the unparseable Retry-After header of the N8n answer");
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
     * N8n's own {@code message} and {@code errors} of an error answer, control characters
     * replaced by a space and cut to {@value #MAX_API_MESSAGE} characters.
     */
    private static String apiMessage(String body) {
        if (body == null || body.isBlank()) {
            return "no readable message";
        }
        Map<String, Object> answer;
        try {
            answer = Json.readObject(body);
        } catch (N8nException e) {
            LOG.debug(
                    "The N8n error answer is not a readable JSON object: {}",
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
