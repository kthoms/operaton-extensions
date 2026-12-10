/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

/** A migration plan is invalid, a definition cannot be resolved, or a step failed. */
public class ProcessMigrationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ProcessMigrationException(String message) {
        super(message);
    }

    public ProcessMigrationException(String message, Throwable cause) {
        super(message, cause);
    }
}
