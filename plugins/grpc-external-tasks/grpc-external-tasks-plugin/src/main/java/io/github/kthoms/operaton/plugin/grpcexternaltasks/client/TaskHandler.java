/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

/**
 * Handles one external task. It runs on a thread of the client's own executor, never on a gRPC thread, so it
 * may block. An exception it throws fails the task with a message that names only the exception class (the
 * engine stores failure messages in its database and shows them in Cockpit) and one retry less; the exception
 * itself is logged by the client.
 */
@FunctionalInterface
public interface TaskHandler {

    TaskResult handle(ExternalTask task, TaskContext context) throws Exception;
}
