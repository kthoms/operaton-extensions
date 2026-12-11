/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

import java.io.Serializable;

/**
 * The body of a Notion error answer, {@code
 * {"object":"error","status":400,"code":"validation_error","message":"...","request_id":"..."}}; see
 * the status codes reference of the Notion API.
 *
 * @param code Notion's machine-readable error code ({@code validation_error}, {@code object_not_found},
 *     {@code rate_limited}, ...); {@code null} when the answer had none or it was not a short token
 * @param message Notion's text; it can quote page titles and property values, so it is never part of an
 *     exception message, only available here for code that catches {@link NotionApiException}; may be
 *     {@code null}
 * @param requestId Notion's {@code request_id}, the reference to quote to Notion support; {@code null}
 *     when absent or not a short token
 * @param rateLimitReason {@code additional_data.rate_limit_reason} of a 429 answer ({@code
 *     public_api_request_blocked} means the integration's API access is restricted and a repeat cannot
 *     help); {@code null} when absent or not a short token
 * @param retryGuidance whether the answer carried {@code additional_data.retry_guidance}: Notion says a
 *     write answered with 503 may have saved its change and must be read again, not repeated
 * @param committedResourceId {@code additional_data.committed_resource_id} of such an answer: the id of
 *     the page a create saved, or the parent block of appended children; {@code null} when absent or not
 *     a short token
 */
public record NotionError(
        String code,
        String message,
        String requestId,
        String rateLimitReason,
        boolean retryGuidance,
        String committedResourceId)
        implements Serializable {

    /** The {@code rate_limit_reason} after which Notion says retrying won't help. */
    public static final String API_REQUEST_BLOCKED = "public_api_request_blocked";

    /** An error answer without {@code additional_data}. */
    public NotionError(String code, String message, String requestId) {
        this(code, message, requestId, null, false, null);
    }

    @Override
    public String toString() {
        return "NotionError[code=" + code + ", requestId=" + requestId + ", rateLimitReason=" + rateLimitReason
                + ", retryGuidance=" + retryGuidance + ", committedResourceId=" + committedResourceId
                + ", message hidden]";
    }
}
