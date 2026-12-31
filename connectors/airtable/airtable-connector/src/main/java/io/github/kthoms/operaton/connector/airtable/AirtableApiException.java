/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

/**
 * The Airtable API answered with an error status. Carries the HTTP status and the parsed error body:
 * the error {@code type} ({@code INVALID_VALUE_FOR_COLUMN}, {@code UNKNOWN_FIELD_NAME}, {@code
 * NOT_FOUND}, {@code ROW_DOES_NOT_EXIST}, ...; see <a
 * href="https://airtable.com/developers/web/api/errors">errors</a>; Airtable sends either {@code
 * {"error":"NOT_FOUND"}} or {@code {"error":{"type":...,"message":...}}}) and Airtable's message text.
 * The exception message names the call, the status and the type only: Airtable's message text can
 * quote field names and cell values, and exception messages end up in the engine database as incident
 * messages. The text is available through {@link #getDetail()} for code that catches the exception.
 */
public class AirtableApiException extends AirtableException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String type;
    private final String detail;

    public AirtableApiException(String message, int status, String type, String detail) {
        super(message);
        this.status = status;
        this.type = type;
        this.detail = detail;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** The error {@code type} of the body, or {@code null} when the answer had none. */
    public String getType() {
        return type;
    }

    /** Airtable's {@code message}; can quote record data, so it is never part of the exception message. */
    public String getDetail() {
        return detail;
    }

    /**
     * The code a {@code bpmnErrorCodes} entry is compared with: the {@link #getType() type}, or {@code
     * HTTP_<status>} when the answer had none.
     */
    public String getErrorCode() {
        return type != null ? type : "HTTP_" + status;
    }

    /**
     * Whether this failure describes the credentials, the permissions, the rate limit or Airtable itself
     * rather than the record: those are never turned into BPMN errors.
     */
    public boolean isTechnical() {
        return status == 401 || status == 403 || status == 429 || status >= 500;
    }
}
