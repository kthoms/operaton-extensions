/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.internal;

import com.google.api.gax.rpc.ApiException;
import java.util.concurrent.ExecutionException;

/**
 * Describes a failure of the Google client without its message: error messages of the client may quote server
 * responses, and incident messages are stored in the engine database. Only the status code or the exception class is
 * named; the cause stays chained for the stack trace.
 */
public final class Failures {

    private Failures() {}

    /** The failure behind an {@link ExecutionException} (the failure of a future), else the failure itself. */
    public static Throwable cause(Throwable failure) {
        return failure instanceof ExecutionException && failure.getCause() != null ? failure.getCause() : failure;
    }

    public static String reason(Throwable thrown) {
        Throwable failure = cause(thrown);
        if (failure instanceof ApiException api) {
            return "status " + api.getStatusCode().getCode();
        }
        return failure.getClass().getSimpleName();
    }
}
