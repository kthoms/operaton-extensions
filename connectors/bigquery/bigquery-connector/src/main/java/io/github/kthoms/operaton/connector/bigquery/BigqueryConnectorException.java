/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

/**
 * A failure of the BigQuery connector: invalid configuration or input, a BigQuery job that ended with an error, a
 * call that ran into its deadline or a size cap. A plain {@link RuntimeException}, never a BPMN error, so a failing
 * service task fails its job, retries and creates an incident. Messages carry the context of the failure (operation,
 * job id, reason, location) and never a secret.
 */
public class BigqueryConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public BigqueryConnectorException(String message) {
        super(message);
    }

    public BigqueryConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
