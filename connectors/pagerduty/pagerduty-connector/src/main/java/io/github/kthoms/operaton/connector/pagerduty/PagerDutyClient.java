/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The PagerDuty Events API v2 calls of one configured service: {@code trigger}, {@code
 * acknowledge} and {@code resolve} on {@code /v2/enqueue}, and {@code change} on {@code
 * /v2/change/enqueue}. A {@code 202} is success; {@code 429} and {@code 5xx} are retried within
 * the configured bounds and reported as {@link PagerDutyErrorKind#RETRYABLE}; {@code 400} and the
 * other client errors are {@link PagerDutyErrorKind#NON_RETRYABLE}. Thread-safe: the {@link
 * HttpClient} is.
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

    private final PagerDutyConfig config;
    private final Sleeper sleeper;
    private final HttpClient http;

    PagerDutyClient(PagerDutyConfig config, Sleeper sleeper) {
        this.config = config;
        this.sleeper = sleeper;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(config.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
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
        return enqueue(ENQUEUE_PATH, "trigger", body);
    }

    private Map<String, Object> dedupOperation(Map<String, Object> parameters, String action) {
        Params params = new Params(parameters, action);
        params.requireKnown(DEDUP_PARAMETERS);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("routing_key", config.getRoutingKey());
        body.put("event_action", action);
        body.put("dedup_key", params.required("dedupKey"));
        return enqueue(ENQUEUE_PATH, action, body);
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
        return enqueue(CHANGE_PATH, "change", body);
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

    private Map<String, Object> enqueue(String path, String label, Map<String, Object> body) {
        String json = Json.write(body);
        int attempt = 0;
        while (true) {
            HttpResponse<String> response = call(path, label, json);
            int status = response.statusCode();
            if (status == 202) {
                return success(response.body());
            }
            PagerDutyErrorKind kind =
                    status == 429 || status >= 500 ? PagerDutyErrorKind.RETRYABLE : PagerDutyErrorKind.NON_RETRYABLE;
            if (kind == PagerDutyErrorKind.RETRYABLE && attempt < config.getMaxRetries()) {
                attempt++;
                Duration wait = waitBeforeRetry(response, attempt);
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
                continue;
            }
            throw new PagerDutyApiException(
                    "PagerDuty " + label + " failed with HTTP " + status + ": " + apiMessage(response.body())
                            + (kind == PagerDutyErrorKind.RETRYABLE ? " (retryable)" : " (not retryable)"),
                    status,
                    kind);
        }
    }

    private HttpResponse<String> call(String path, String label, String json) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(config.getBaseUrl() + path))
                .timeout(config.getRequestTimeout())
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new PagerDutyException(
                    "PagerDuty " + label + " could not be sent to " + config.getBaseUrl() + ": "
                            + e.getClass().getSimpleName(),
                    e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PagerDutyException("PagerDuty " + label + " was interrupted", e);
        }
    }

    private Duration waitBeforeRetry(HttpResponse<String> response, int attempt) {
        Optional<String> retryAfter = response.headers().firstValue("Retry-After");
        if (retryAfter.isPresent()) {
            try {
                long seconds = Long.parseLong(retryAfter.get().trim());
                if (seconds >= 0) {
                    return Duration.ofSeconds(seconds);
                }
            } catch (NumberFormatException e) {
                LOG.debug("Ignoring a non-numeric Retry-After header of the PagerDuty answer");
            }
        }
        return config.getRetryDelay().multipliedBy(attempt);
    }

    private static Map<String, Object> success(String body) {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> answer;
        try {
            answer = Json.readObject(body);
        } catch (PagerDutyException e) {
            throw new PagerDutyException("PagerDuty accepted the event (HTTP 202) but its answer is not JSON", e);
        }
        copy(answer, "status", result, "status");
        copy(answer, "message", result, "message");
        copy(answer, "dedup_key", result, "dedupKey");
        return result;
    }

    private static void copy(Map<String, Object> from, String fromKey, Map<String, Object> to, String toKey) {
        Object value = from.get(fromKey);
        if (value != null) {
            to.put(toKey, value);
        }
    }

    private static String apiMessage(String body) {
        try {
            Object message = Json.readObject(body).get("message");
            return message == null ? "no message" : message.toString();
        } catch (PagerDutyException e) {
            return "no readable message";
        }
    }
}
