/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

import java.util.List;
import java.util.Objects;

/**
 * The result of a migration run or a dry run.
 *
 * @param mode                   dry run or executed
 * @param sourceProcessDefinitionId resolved source definition id
 * @param targetProcessDefinitionId resolved target definition id
 * @param planErrors             problems found validating the plan; no instance was touched when not empty
 * @param instances              one entry per process instance that was processed or skipped (suspended
 *                               instances of the source definition are listed as {@code SKIPPED})
 */
public record MigrationReport(
        Mode mode,
        String sourceProcessDefinitionId,
        String targetProcessDefinitionId,
        List<String> planErrors,
        List<InstanceReport> instances) {

    /** Whether the changes were committed. */
    public enum Mode {
        DRY_RUN,
        EXECUTED
    }

    public MigrationReport {
        Objects.requireNonNull(mode, "mode");
        planErrors = List.copyOf(planErrors);
        instances = List.copyOf(instances);
    }

    /** Number of instances with the given status. */
    public long count(InstanceReport.Status status) {
        return instances.stream().filter(i -> i.status() == status).count();
    }

    /** Whether the plan is invalid or an instance failed (dry run: would fail). Skipped instances are not failures. */
    public boolean hasFailures() {
        return !planErrors.isEmpty() || count(InstanceReport.Status.FAILED) > 0;
    }

    /** A plain-text rendering for logs and consoles. */
    public String toText() {
        StringBuilder text = new StringBuilder();
        text.append(mode == Mode.DRY_RUN ? "Dry run" : "Migration")
                .append(": ")
                .append(sourceProcessDefinitionId)
                .append(" -> ")
                .append(targetProcessDefinitionId)
                .append('\n');
        planErrors.forEach(e -> text.append("  PLAN ERROR: ").append(e).append('\n'));
        for (InstanceReport instance : instances) {
            text.append("  ")
                    .append(instance.processInstanceId())
                    .append(' ')
                    .append(instance.status())
                    .append('\n');
            instance.actions().forEach(a -> text.append("    ").append(a).append('\n'));
            if (instance.status() == InstanceReport.Status.SKIPPED) {
                text.append("    SKIPPED: ").append(instance.reason()).append('\n');
            } else if (instance.reason() != null) {
                text.append("    ERROR: ").append(instance.reason()).append('\n');
            }
        }
        text.append("  ")
                .append(count(InstanceReport.Status.MIGRATED))
                .append(" migrated, ")
                .append(count(InstanceReport.Status.WOULD_MIGRATE))
                .append(" would migrate, ")
                .append(count(InstanceReport.Status.FAILED))
                .append(" failed, ")
                .append(count(InstanceReport.Status.SKIPPED))
                .append(" skipped\n");
        return text.toString();
    }
}
