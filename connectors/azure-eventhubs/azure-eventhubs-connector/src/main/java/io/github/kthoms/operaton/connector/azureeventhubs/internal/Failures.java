/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import com.azure.core.amqp.exception.AmqpErrorCondition;
import com.azure.core.amqp.exception.AmqpException;
import com.azure.core.exception.HttpResponseException;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import reactor.core.Exceptions;

/**
 * Describes a failure of the Azure client without its message: error messages of the client quote the namespace, the
 * entity and sometimes server responses, and incident messages are stored in the engine database. Only the reason or
 * the exception class is named; the cause stays chained for the stack trace.
 */
public final class Failures {

    /**
     * The AMQP conditions after which a producer cannot be used again: the event hub does not exist or is disabled,
     * access was refused or revoked, or the service closed the connection. Link-level conditions are left out: the
     * client reopens a link by itself.
     */
    private static final Set<AmqpErrorCondition> ENTITY_OR_CONNECTION = EnumSet.of(
            AmqpErrorCondition.NOT_FOUND,
            AmqpErrorCondition.ENTITY_DISABLED_ERROR,
            AmqpErrorCondition.UNAUTHORIZED_ACCESS,
            AmqpErrorCondition.PUBLISHER_REVOKED_ERROR,
            AmqpErrorCondition.CONNECTION_FORCED,
            AmqpErrorCondition.CONNECTION_FRAMING_ERROR,
            AmqpErrorCondition.CONNECTION_REDIRECT);

    private Failures() {}

    /**
     * Whether the service refused or took a receive link because another reader with an owner level holds the
     * partition ({@code amqp:link:stolen}, anywhere in the cause chain).
     */
    public static boolean isLinkStolen(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof AmqpException amqp && amqp.getErrorCondition() == AmqpErrorCondition.LINK_STOLEN) {
                return true;
            }
            if (current.getCause() == current) {
                return false;
            }
        }
        return false;
    }

    /**
     * Whether a failure means that the client (a producer) cannot be used again: an {@link AmqpException} with one of
     * the entity or connection conditions, anywhere in the cause chain.
     */
    public static boolean isEntityOrConnectionFailure(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof AmqpException amqp && ENTITY_OR_CONNECTION.contains(amqp.getErrorCondition())) {
                return true;
            }
            if (current.getCause() == current) {
                return false;
            }
        }
        return false;
    }

    /**
     * A copy of a failure and its causes without any message: each is a {@link RuntimeException} whose message is only
     * the class name of the original (and its reason, see {@link #reason}), with the original stack trace. For
     * failures whose message may quote a connection string, and with it a key: the copy can be chained as a cause and
     * logged with its stack trace without leaking it.
     */
    public static RuntimeException withoutMessages(Throwable failure) {
        RuntimeException copy = new RuntimeException(
                failure.getClass().getName() + " (" + reason(failure)
                        + "; message left out, it may quote a credential)",
                failure.getCause() == null || failure.getCause() == failure
                        ? null
                        : withoutMessages(failure.getCause()));
        copy.setStackTrace(failure.getStackTrace());
        return copy;
    }

    /** The failure behind a wrapper exception (the failure of a future), else the failure itself. */
    public static Throwable cause(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof ExecutionException || current instanceof CompletionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /**
     * The reason of a failure, without its message: the AMQP condition, the HTTP status, "timeout", or the class name.
     * A failure after the client's retries ran out (Reactor's retry-exhausted exception, which the client throws for
     * a try that timed out on every attempt, also with zero retries) names the reason of its last attempt, so a timeout
     * reads "retries exhausted (timeout)" and not the bare wrapper class.
     */
    public static String reason(Throwable thrown) {
        Throwable failure = cause(thrown);
        if (Exceptions.isRetryExhausted(failure)) {
            Throwable last = failure.getCause();
            return last == null || last == failure ? "retries exhausted" : "retries exhausted (" + reason(last) + ")";
        }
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
