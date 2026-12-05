/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.client;

import java.time.Duration;

/** What a handler can do while it works on a task, besides returning its result. */
public interface TaskContext {

    /** Extends the lock of the task by {@code duration} from now. */
    void extendLock(Duration duration);

    /** The content of a local bytes or file variable of the task's execution. */
    byte[] binaryVariable(String name);
}
