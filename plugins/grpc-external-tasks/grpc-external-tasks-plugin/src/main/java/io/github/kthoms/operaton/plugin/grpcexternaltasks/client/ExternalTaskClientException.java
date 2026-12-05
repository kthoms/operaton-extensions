/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import io.grpc.Status;

/** A call the server answered with an error status. The message never contains a variable value. */
public class ExternalTaskClientException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final Status.Code code;

    public ExternalTaskClientException(Status status) {
        super(
                status.getCode() + (status.getDescription() == null ? "" : ": " + status.getDescription()),
                status.getCause());
        this.code = status.getCode();
    }

    /** The gRPC status code, e.g. NOT_FOUND (no such task), FAILED_PRECONDITION (not locked by this worker). */
    public Status.Code code() {
        return code;
    }
}
