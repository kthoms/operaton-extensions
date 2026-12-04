/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import java.util.Optional;
import java.util.UUID;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.BadUserRequestException;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.exception.NullValueException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides which exceptions are errors the caller caused and may read the message of. Only the named
 * exceptions below are reported with their message; every other exception (a persistence error with its SQL,
 * a failing script or delegate, a bug) is logged under an error id and reported to the client as that id only.
 */
public final class GraphQlApiErrors {

    private static final Logger LOG = LoggerFactory.getLogger(GraphQlApiErrors.class);

    private GraphQlApiErrors() {}

    /** The classification of a user error, or empty when {@code ex} is an unexpected failure. */
    public static Optional<GraphQlApiErrorType> classify(Throwable ex) {
        if (ex instanceof AuthenticationRequiredException) {
            return Optional.of(GraphQlApiErrorType.UNAUTHORIZED);
        }
        if (ex instanceof AuthorizationException) {
            return Optional.of(GraphQlApiErrorType.FORBIDDEN);
        }
        if (ex instanceof OptimisticLockingException) {
            return Optional.of(GraphQlApiErrorType.CONFLICT);
        }
        if (ex instanceof GraphQlApiArgumentException
                || ex instanceof BadUserRequestException // includes NotFoundException and NotValidException
                || ex instanceof NullValueException
                || ex instanceof MismatchingMessageCorrelationException) {
            return Optional.of(GraphQlApiErrorType.BAD_REQUEST);
        }
        return Optional.empty();
    }

    /** The message a client gets for a classified error. */
    public static String message(Throwable ex, GraphQlApiErrorType type) {
        if (type == GraphQlApiErrorType.CONFLICT) {
            return "the data was changed concurrently by another operation, retry the operation";
        }
        return ex.getMessage();
    }

    /** Logs an unexpected failure with a fresh error id and returns the message for the client. */
    public static String logUnexpected(Throwable ex) {
        String errorId = UUID.randomUUID().toString();
        LOG.error("GraphQL operation failed unexpectedly, error id {}", errorId, ex);
        return "internal error, error id " + errorId + " (see the server log)";
    }
}
