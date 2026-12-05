/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.grpc.Status;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.exception.NotFoundException;
import org.operaton.bpm.engine.exception.NotValidException;
import org.operaton.bpm.engine.exception.NullValueException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maps a failure to the status the caller gets. The decision is made by the exception <em>type</em>, never
 * by its message, and the description is a fixed text: engine and library messages can contain process data
 * (a failing JSON parser quotes the text it read) and must neither reach the caller nor the log. The log line
 * names the operation and the classes of the exception and its causes.
 */
public final class StatusMapper {

    private static final Logger LOG = LoggerFactory.getLogger(StatusMapper.class);

    private StatusMapper() {}

    public static Status toStatus(String operation, Throwable failure) {
        if (failure instanceof RequestException request) {
            return Status.fromCode(request.code()).withDescription(request.getMessage());
        }
        if (failure instanceof AuthorizationException) {
            return Status.PERMISSION_DENIED.withDescription(
                    "the authenticated user is not authorized for this operation");
        }
        if (failure instanceof NullValueException || failure instanceof NotFoundException) {
            return Status.NOT_FOUND.withDescription("the external task or variable does not exist");
        }
        if (failure instanceof NotValidException) {
            return Status.INVALID_ARGUMENT.withDescription("the engine rejected an argument of the request");
        }
        if (failure instanceof org.operaton.bpm.engine.BadUserRequestException) {
            // the engine raises this for a task that is not locked by the worker, among other state conflicts
            return Status.FAILED_PRECONDITION.withDescription(
                    "the request does not match the state of the external task (is it locked by this worker?)");
        }
        if (failure instanceof OptimisticLockingException) {
            return Status.ABORTED.withDescription("the external task was modified concurrently, retry");
        }
        LOG.error("{} failed: {}", operation, Failures.describe(failure));
        return Status.INTERNAL.withDescription("the engine failed to process the request, see the server log");
    }
}
