/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import com.azure.core.amqp.exception.AmqpException;
import com.azure.core.exception.HttpResponseException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

/**
 * Describes a failure of the Azure client without its message: error messages of the client quote the namespace, the
 * entity and sometimes server responses, and incident messages are stored in the engine database. Only the reason or
 * the exception class is named; the cause stays chained for the stack trace.
 */
public final class Failures {

    private Failures() {}

    /** The failure behind a wrapper exception (the failure of a future), else the failure itself. */
    public static Throwable cause(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof ExecutionException || current instanceof CompletionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    public static String reason(Throwable thrown) {
        Throwable failure = cause(thrown);
        if (failure instanceof AmqpException amqp) {
            return "AMQP error " + amqp.getErrorCondition();
        }
        if (failure instanceof HttpResponseException http && http.getResponse() != null) {
            return "HTTP status " + http.getResponse().getStatusCode();
        }
        if (failure instanceof TimeoutException) {
            return "timeout";
        }
        return failure.getClass().getSimpleName();
    }
}
