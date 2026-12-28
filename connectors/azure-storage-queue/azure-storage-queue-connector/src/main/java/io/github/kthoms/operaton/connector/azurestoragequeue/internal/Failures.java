/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.internal;

import com.azure.storage.queue.models.QueueStorageException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Describes a failure of the Azure client without its message: error messages of the client quote the request URL (which
 * may carry a SAS signature), the account and the service's error body, and incident messages are stored in the engine
 * database. Only the HTTP status, the service's error code (when it has the form of one) or the exception class is
 * named. Not API.
 */
public final class Failures {

    private static final Pattern ERROR_CODE = Pattern.compile("[A-Za-z]{1,64}");
    private static final int MAX_DEPTH = 16;

    private Failures() {}

    /** The failure behind a wrapper exception (the failure of a future or a reactive block), else the failure itself. */
    public static Throwable cause(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; depth < MAX_DEPTH && current.getCause() != null; depth++) {
            if (current instanceof ExecutionException
                    || current instanceof CompletionException
                    || current.getClass().getName().equals("reactor.core.Exceptions$ReactiveException")) {
                current = current.getCause();
            } else {
                break;
            }
        }
        return current;
    }

    /** The service's answer in the cause chain of a failure (the synchronous client wraps it), or {@code null}. */
    private static QueueStorageException service(Throwable thrown) {
        Throwable current = thrown;
        for (int depth = 0; depth < MAX_DEPTH && current != null; depth++) {
            if (current instanceof QueueStorageException service) {
                return service;
            }
            current = current.getCause();
        }
        return null;
    }

    /** The HTTP status of a service answer, or 0 when the failure is not one. */
    public static int status(Throwable thrown) {
        QueueStorageException service = service(thrown);
        return service == null ? 0 : service.getStatusCode();
    }

    /** The service's error code of a failure ({@code MessageNotFound}), or {@code null}. */
    public static String errorCode(Throwable thrown) {
        QueueStorageException service = service(thrown);
        if (service != null && service.getErrorCode() != null) {
            String code = service.getErrorCode().toString();
            return ERROR_CODE.matcher(code).matches() ? code : null;
        }
        return null;
    }

    /** A short, safe description: {@code HTTP 404 QueueNotFound}, {@code timeout} or the exception's class name. */
    public static String reason(Throwable thrown) {
        Throwable failure = cause(thrown);
        QueueStorageException service = service(thrown);
        if (service != null) {
            String code = errorCode(service);
            return "HTTP " + service.getStatusCode() + (code != null ? " " + code : "");
        }
        if (failure instanceof TimeoutException || hasTimeoutCause(failure)) {
            return "timeout";
        }
        return failure.getClass().getSimpleName();
    }

    private static boolean hasTimeoutCause(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; depth < MAX_DEPTH && current != null; depth++) {
            if (current instanceof TimeoutException || current instanceof java.net.http.HttpTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
