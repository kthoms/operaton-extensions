/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

/** The request payload exceeds the limit of the invocation type; thrown before any call is made. */
public class LambdaPayloadTooLargeException extends LambdaConnectorException {

    private static final long serialVersionUID = 1L;

    private final long size;
    private final long limit;

    public LambdaPayloadTooLargeException(String message, long size, long limit) {
        super(message);
        this.size = size;
        this.limit = limit;
    }

    /** The size of the payload in bytes. */
    public long getSize() {
        return size;
    }

    /** The limit that applied, in bytes. */
    public long getLimit() {
        return limit;
    }
}
