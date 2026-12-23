/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

/**
 * A BigQuery job that ended with an error. Carries what BigQuery reports about it: the job id, the {@code reason}
 * (for example {@code invalidQuery}, {@code bytesBilledLimitExceeded}, {@code rateLimitExceeded}) and the
 * {@code location} of the error in the query or the input (for example {@code query:1}).
 */
public class BigqueryJobException extends BigqueryConnectorException {

    private static final long serialVersionUID = 1L;

    private final String jobId;
    private final String reason;
    private final String errorLocation;

    public BigqueryJobException(String message, String jobId, String reason, String errorLocation) {
        super(message);
        this.jobId = jobId;
        this.reason = clean(reason);
        this.errorLocation = clean(errorLocation);
    }

    /** The BigQuery job id, or {@code null} for a failure that has no job (a streaming insert). */
    public String getJobId() {
        return jobId;
    }

    /** The reason BigQuery gave, or {@code null}. */
    public String getReason() {
        return reason;
    }

    /** Where in the query or input BigQuery found the error, or {@code null}. */
    public String getErrorLocation() {
        return errorLocation;
    }
}
