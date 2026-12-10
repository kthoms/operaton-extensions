/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

/**
 * The ServiceNow REST API answered with an error status. Carries the HTTP status and the parsed
 * {@code error} object ({@link ServiceNowError}). The exception message names the call and the status
 * only: ServiceNow's message text can quote record values, and exception messages end up in the
 * engine database as incident messages.
 */
public class ServiceNowApiException extends ServiceNowException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final ServiceNowError error;

    /**
     * @param error the parsed error object; may be {@code null} when the answer had none
     */
    public ServiceNowApiException(String message, int status, ServiceNowError error) {
        super(message);
        this.status = status;
        this.error = error;
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** The parsed error object, or {@code null} when the answer was not a ServiceNow error answer. */
    public ServiceNowError getError() {
        return error;
    }

    /**
     * The code that selects this failure in {@code bpmnErrorCodes}: {@code BAD_REQUEST} (400),
     * {@code FORBIDDEN} (403), {@code NOT_FOUND} (404) or {@code CONFLICT} (409); {@code null} for every
     * other status (authentication, throttling, server errors), which can never become a BPMN error.
     */
    public String getErrorCode() {
        return switch (status) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            default -> null;
        };
    }
}
