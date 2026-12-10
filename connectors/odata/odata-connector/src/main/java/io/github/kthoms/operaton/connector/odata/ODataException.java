/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata;

/**
 * An OData call cannot be made or its answer cannot be used: invalid configuration, invalid call
 * parameters, a credentials problem, an answer that lacks what the operation needs, or a transport
 * failure. Messages never contain secrets, tokens or entity data.
 */
public class ODataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ODataException(String message) {
        super(message);
    }

    public ODataException(String message, Throwable cause) {
        super(message, cause);
    }
}
