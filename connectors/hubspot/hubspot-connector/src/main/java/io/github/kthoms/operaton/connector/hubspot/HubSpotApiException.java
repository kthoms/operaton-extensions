/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot;

import java.util.List;

/**
 * The HubSpot API answered with an error status. Carries the HTTP status and the parsed error
 * body: the {@code category} ({@code CONFLICT}, {@code VALIDATION_ERROR}, {@code OBJECT_NOT_FOUND},
 * {@code RATE_LIMITS}, ...; see <a href="https://developers.hubspot.com/docs/api-reference/error-handling">error
 * handling</a>), the {@code correlationId} HubSpot support asks for, the codes of the detail errors
 * and HubSpot's message text. The exception message names the call, the status, the category, the
 * codes and the correlation id only: HubSpot's message text can quote record values (an email address,
 * an existing record id), and exception messages end up in the engine database as incident messages.
 * The text is available through {@link #getDetail()} for code that catches the exception.
 */
public class HubSpotApiException extends HubSpotException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String category;
    private final String correlationId;
    private final List<String> codes;
    private final String detail;

    public HubSpotApiException(
            String message, int status, String category, String correlationId, List<String> codes, String detail) {
        super(message);
        this.status = status;
        this.category = category;
        this.correlationId = correlationId;
        this.codes = List.copyOf(codes);
        this.detail = detail;
    }

    /** The HTTP status of the answer (207 for a batch answer that reports an error). */
    public int getStatus() {
        return status;
    }

    /** The {@code category} of the error body, or {@code null} when the answer had none. */
    public String getCategory() {
        return category;
    }

    /** The {@code correlationId} of the error body, or {@code null}. */
    public String getCorrelationId() {
        return correlationId;
    }

    /** The {@code code} of each detail error of the body ({@code PROPERTY_DOESNT_EXIST}, ...), possibly empty. */
    public List<String> getCodes() {
        return codes;
    }

    /** HubSpot's {@code message}; can quote record data, so it is never part of the exception message. */
    public String getDetail() {
        return detail;
    }

    /**
     * The code a {@code bpmnErrorCodes} entry is compared with: the {@link #getCategory() category}, or
     * {@code HTTP_<status>} when the answer had none.
     */
    public String getErrorCode() {
        return category != null ? category : "HTTP_" + status;
    }

    /**
     * Whether this failure describes the credentials, the permissions, the rate limit or HubSpot itself
     * rather than the record: those are never turned into BPMN errors.
     */
    public boolean isTechnical() {
        return status == 401 || status == 403 || status == 429 || status >= 500;
    }
}
