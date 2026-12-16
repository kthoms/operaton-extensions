/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import org.operaton.connect.ConnectorException;

/**
 * Thrown for every failure of a Google Cloud Storage operation or of its configuration. The message names the
 * operation, bucket and key involved; credentials never appear in it.
 */
public class GcsConnectorException extends ConnectorException {

    private static final long serialVersionUID = 1L;

    public GcsConnectorException(String message) {
        super(message);
    }

    public GcsConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
