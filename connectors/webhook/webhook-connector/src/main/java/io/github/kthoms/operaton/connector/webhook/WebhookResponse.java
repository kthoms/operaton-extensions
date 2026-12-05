/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

/**
 * The outcome of a delivery: an HTTP status, optional headers and a small JSON body. Immutable.
 *
 * <table>
 *   <caption>Status codes</caption>
 *   <tr><td>202</td><td>a process instance was started; the body carries its id</td></tr>
 *   <tr><td>200</td><td>a message was correlated; the body carries the id of the instance</td></tr>
 *   <tr><td>409 or 200</td><td>duplicate delivery (idempotency key seen before), nothing was started</td></tr>
 *   <tr><td>401, 403</td><td>missing, or wrong credentials / signature / token</td></tr>
 *   <tr><td>404</td><td>unknown route, or no process is waiting for the message</td></tr>
 *   <tr><td>405, 413, 415, 422</td><td>method not POST, body too large, content type unusable, payload does not fit
 *       the mapping</td></tr>
 *   <tr><td>500, 503</td><td>engine failure; 503 when retrying may succeed</td></tr>
 * </table>
 */
public final class WebhookResponse {

    private final int status;
    private final String code;
    private final String routeId;
    private final String processInstanceId;
    private final String businessKey;
    private final String message;
    private final String errorId;
    private final Map<String, String> headers;

    private WebhookResponse(
            int status,
            String code,
            String routeId,
            String processInstanceId,
            String businessKey,
            String message,
            String errorId,
            Map<String, String> headers) {
        this.status = status;
        this.code = code;
        this.routeId = routeId;
        this.processInstanceId = processInstanceId;
        this.businessKey = businessKey;
        this.message = message;
        this.errorId = errorId;
        this.headers = Map.copyOf(headers);
    }

    /** 202: a process instance was started. */
    public static WebhookResponse accepted(String routeId, String processInstanceId, String businessKey) {
        return new WebhookResponse(202, "accepted", routeId, processInstanceId, businessKey, null, null, Map.of());
    }

    /** 200: a message was correlated. */
    public static WebhookResponse correlated(String routeId, String processInstanceId, String businessKey) {
        return new WebhookResponse(200, "correlated", routeId, processInstanceId, businessKey, null, null, Map.of());
    }

    /** A duplicate delivery; {@code status} is 409 or 200 as the route configures. */
    public static WebhookResponse duplicate(int status, String routeId, String originalResult) {
        return new WebhookResponse(
                status,
                "duplicate",
                routeId,
                originalResult,
                null,
                "this delivery was already received (same idempotency key)",
                null,
                Map.of());
    }

    /** An error response. */
    public static WebhookResponse error(
            int status, String code, String routeId, String message, String errorId, Map<String, String> headers) {
        return new WebhookResponse(status, code, routeId, null, null, message, errorId, headers);
    }

    /** The HTTP status code. */
    public int status() {
        return status;
    }

    /** {@code accepted}, {@code correlated}, {@code duplicate} or the error code. */
    public String code() {
        return code;
    }

    /** The id of the route, {@code null} when the route is unknown. */
    public String routeId() {
        return routeId;
    }

    /**
     * The id of the process instance that was started or correlated (for a duplicate: the one recorded for the first
     * delivery, when known); {@code null} otherwise.
     */
    public String processInstanceId() {
        return processInstanceId;
    }

    /** The business key of the started or correlated instance, {@code null} when none. */
    public String businessKey() {
        return businessKey;
    }

    /** The human-readable explanation of an error, {@code null} on success. */
    public String message() {
        return message;
    }

    /** The id under which an engine failure was logged, {@code null} for other responses. */
    public String errorId() {
        return errorId;
    }

    /** Extra response headers such as {@code WWW-Authenticate}, {@code Allow} or {@code Retry-After}. */
    public Map<String, String> headers() {
        return headers;
    }

    /** Whether the status is 2xx. */
    public boolean isSuccess() {
        return status >= 200 && status < 300;
    }

    /** The JSON body, always an object with {@code status}, and {@code error} for failures. */
    public String body() {
        ObjectNode json = JsonNodeFactory.instance.objectNode();
        if (status < 300) {
            json.put("status", code);
        } else if (code.equals("duplicate")) {
            json.put("status", "duplicate");
        } else {
            json.put("status", "error");
            json.put("error", code);
        }
        if (routeId != null) {
            json.put("route", routeId);
        }
        if (processInstanceId != null) {
            json.put("processInstanceId", processInstanceId);
        }
        if (businessKey != null) {
            json.put("businessKey", businessKey);
        }
        if (message != null) {
            json.put("message", message);
        }
        if (errorId != null) {
            json.put("errorId", errorId);
        }
        return json.toString();
    }

    @Override
    public String toString() {
        return "WebhookResponse[" + status + " " + code + "]";
    }
}
