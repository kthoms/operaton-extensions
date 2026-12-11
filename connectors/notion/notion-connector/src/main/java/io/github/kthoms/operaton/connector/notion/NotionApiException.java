/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion;

/**
 * The Notion API answered with an error status. Carries the HTTP status and the parsed error body
 * ({@link NotionError}). The exception message names the call, the status and Notion's error
 * {@code code} only: Notion's message text can quote property values, and exception messages end up in
 * the engine database as incident messages.
 */
public class NotionApiException extends NotionException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final NotionError error;

    /**
     * @param error the parsed error body; may be {@code null} when the answer had none
     */
    public NotionApiException(String message, int status, NotionError error) {
        super(message);
        this.status = status;
        this.error = error;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** The parsed error body, or {@code null} when the answer was not a Notion error answer. */
    public NotionError getError() {
        return error;
    }

    /**
     * The code that selects this failure in {@code bpmnErrorCodes}, derived from Notion's error code:
     * {@code VALIDATION_ERROR} ({@code validation_error}), {@code OBJECT_NOT_FOUND} ({@code
     * object_not_found}), {@code RESTRICTED_RESOURCE} ({@code restricted_resource}) or {@code
     * CONFLICT_ERROR} ({@code conflict_error}); {@code null} for every other failure (authentication,
     * rate limiting, malformed requests, server errors), which can never become a BPMN error.
     */
    public String getErrorCode() {
        if (error == null || error.code() == null) {
            return null;
        }
        return switch (error.code()) {
            case "validation_error" -> "VALIDATION_ERROR";
            case "object_not_found" -> "OBJECT_NOT_FOUND";
            case "restricted_resource" -> "RESTRICTED_RESOURCE";
            case "conflict_error" -> "CONFLICT_ERROR";
            default -> null;
        };
    }
}
