/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

/** The requested object (or generation) or the bucket does not exist. */
public class GcsNotFoundException extends GcsConnectorException {

    private static final long serialVersionUID = 1L;

    public GcsNotFoundException(String message) {
        super(message);
    }

    public GcsNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
