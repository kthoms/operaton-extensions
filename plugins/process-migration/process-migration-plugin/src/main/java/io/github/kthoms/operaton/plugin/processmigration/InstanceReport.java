/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

import java.util.List;
import java.util.Objects;

/**
 * The outcome for one process instance.
 *
 * @param processInstanceId the instance in the source definition
 * @param status            what happened or, in a dry run, what would happen
 * @param actions           what the steps did, in order (variable names and types, never values); for a
 *                          failed instance, what ran before the failure and was rolled back
 * @param reason            why the instance failed or was skipped: set exactly when {@code status} is
 *                          {@link Status#FAILED} or {@link Status#SKIPPED}, else {@code null}. For a failure it
 *                          is the exception class and message, which can contain values from your conversions
 */
public record InstanceReport(String processInstanceId, Status status, List<String> actions, String reason) {

    /** Outcome of one instance. */
    public enum Status {
        /** The instance was migrated and the change is committed. */
        MIGRATED,
        /** Dry run: all steps ran, the instance would be migrated. The change was rolled back. */
        WOULD_MIGRATE,
        /** A step failed (dry run: would fail). The instance is unchanged. */
        FAILED,
        /** Not selected for the migration, see {@code reason} (a suspended instance). It stays in the source definition. */
        SKIPPED
    }

    public InstanceReport {
        Objects.requireNonNull(processInstanceId, "processInstanceId");
        Objects.requireNonNull(status, "status");
        actions = List.copyOf(actions);
        if ((status == Status.FAILED || status == Status.SKIPPED) != (reason != null)) {
            throw new IllegalArgumentException("reason must be set exactly when the status is FAILED or SKIPPED");
        }
    }
}
