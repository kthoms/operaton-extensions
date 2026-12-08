/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.util.List;

/**
 * The Salesforce REST API answered with an error status. Carries the HTTP status and the parsed
 * error array ({@link SalesforceError}). The exception message names the call, the status, the
 * error codes and the field names only: Salesforce's message text can quote record values, and
 * exception messages end up in the engine database as incident messages.
 */
public class SalesforceApiException extends SalesforceException {

    private static final long serialVersionUID = 1L;

    /** Pseudo error code for HTTP 300: an upsert or a lookup by external id matched several records. */
    public static final String MULTIPLE_CHOICES = "MULTIPLE_CHOICES";

    private final int status;
    private final List<SalesforceError> errors;

    public SalesforceApiException(String message, int status, List<SalesforceError> errors) {
        super(message);
        this.status = status;
        this.errors = List.copyOf(errors);
    }

    /** The HTTP status of the answer. */
    public int getStatus() {
        return status;
    }

    /** The parsed errors, possibly empty when the answer was not a Salesforce error array. */
    public List<SalesforceError> getErrors() {
        return errors;
    }

    /**
     * The first error code: {@link #MULTIPLE_CHOICES} for HTTP 300, otherwise the {@code errorCode}
     * of the first error, or {@code null} when the answer had none.
     */
    public String getErrorCode() {
        if (status == 300) {
            return MULTIPLE_CHOICES;
        }
        return errors.isEmpty() ? null : errors.get(0).errorCode();
    }
}
