/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

/**
 * The call carries credentials that are wrong. The message is returned to the caller: it must not contain
 * the credentials or say which part was wrong.
 */
public class GrpcAuthenticationException extends Exception {

    private static final long serialVersionUID = 1L;

    public GrpcAuthenticationException(String message) {
        super(message);
    }

    public GrpcAuthenticationException(String message, Throwable cause) {
        super(message, cause);
    }
}
