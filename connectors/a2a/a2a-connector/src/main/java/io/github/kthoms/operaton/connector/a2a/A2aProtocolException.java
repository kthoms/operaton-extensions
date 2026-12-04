/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

/** The remote agent answered a JSON-RPC call with an error object. */
public class A2aProtocolException extends A2aException {

    private static final long serialVersionUID = 1L;

    private final int code;
    private final String reason;

    public A2aProtocolException(int code, String reason, String message) {
        super("The agent answered with the JSON-RPC error " + code + (reason == null ? "" : " (" + reason + ")") + ": "
                + message);
        this.code = code;
        this.reason = reason;
    }

    /** The JSON-RPC error code, for example -32001 for TaskNotFoundError. */
    public int getCode() {
        return code;
    }

    /** The {@code reason} of the google.rpc.ErrorInfo detail, for example {@code TASK_NOT_FOUND}; may be null. */
    public String getReason() {
        return reason;
    }
}
