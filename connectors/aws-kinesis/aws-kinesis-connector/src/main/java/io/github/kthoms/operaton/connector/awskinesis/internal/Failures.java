/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.internal;

import java.io.IOException;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.core.exception.SdkClientException;

/**
 * Describes a failure of the AWS SDK without its message: the message of an AWS error quotes the service's text (which
 * can name resources, principals and request details) and the message of a client error can quote an endpoint or a
 * profile, and incident messages are stored in the engine database. Only the AWS error code, the HTTP status, the
 * request id or the failure class is named; a copy of the cause chain without messages is chained for the stack trace.
 * Not API.
 */
public final class Failures {

    private Failures() {}

    /**
     * The reason of a failure, without its message: the AWS error code, the HTTP status and the request id of a service
     * error, "timeout" of a call that ran out of time, "I/O error" of a failed connection, else the class name.
     */
    public static String reason(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof AwsServiceException service) {
                StringBuilder text = new StringBuilder("AWS error ");
                text.append(
                        service.awsErrorDetails() != null
                                        && service.awsErrorDetails().errorCode() != null
                                ? service.awsErrorDetails().errorCode()
                                : "(no code)");
                text.append(" (HTTP status ").append(service.statusCode());
                if (service.requestId() != null) {
                    text.append(", request id ").append(service.requestId());
                }
                return text.append(')').toString();
            }
            if (current instanceof ApiCallTimeoutException || current instanceof ApiCallAttemptTimeoutException) {
                return "timeout";
            }
            if (current instanceof IOException) {
                return "I/O error (" + current.getClass().getSimpleName() + ")";
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return failure instanceof SdkClientException
                ? "client error (" + failure.getClass().getSimpleName() + ")"
                : failure.getClass().getSimpleName();
    }

    /** The AWS error code of a service error, {@code null} for any other failure. */
    public static String errorCode(Throwable failure) {
        if (failure instanceof AwsServiceException service && service.awsErrorDetails() != null) {
            return service.awsErrorDetails().errorCode();
        }
        return null;
    }

    /**
     * A copy of a failure and its causes without any message: each is a {@link RuntimeException} whose message is only
     * the class name of the original and its {@link #reason}, with the original stack trace. The copy can be chained as
     * a cause and logged with its stack trace without leaking what the original message quoted.
     */
    public static RuntimeException withoutMessages(Throwable failure) {
        RuntimeException copy = new RuntimeException(
                failure.getClass().getName() + " (" + reason(failure) + "; message left out, it may quote remote text)",
                failure.getCause() == null || failure.getCause() == failure
                        ? null
                        : withoutMessages(failure.getCause()));
        copy.setStackTrace(failure.getStackTrace());
        return copy;
    }
}
