/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

/**
 * Thrown by {@link Migrator#migrate} when a process instance could not be migrated and the migrator
 * aborts on failure. The failing instance is rolled back; instances migrated before it stay migrated.
 * The report lists both.
 */
public class MigrationFailedException extends ProcessMigrationException {

    private static final long serialVersionUID = 1L;

    private final transient MigrationReport report;

    public MigrationFailedException(String message, Throwable cause, MigrationReport report) {
        super(message, cause);
        this.report = report;
    }

    public MigrationReport getReport() {
        return report;
    }
}
