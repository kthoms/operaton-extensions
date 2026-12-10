/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration.example;

import io.github.kthoms.operaton.plugin.processmigration.MigrationReport;
import io.github.kthoms.operaton.plugin.processmigration.Migrator;
import io.github.kthoms.operaton.plugin.processmigration.plan.MigrationPlan;
import io.github.kthoms.operaton.plugin.processmigration.plan.ProcessDefinitionSpec;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.model.ModelStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableDeleteStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableStep;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.stereotype.Service;

/**
 * Moves the running orders from version 1 of the order process to the latest version. Version 2
 * stores the amount as a number under a new name and no longer needs the legacy flag.
 */
@Service
public class OrderMigration {

    private final ProcessEngine processEngine;

    public OrderMigration(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }

    /** The plan: map equal activities, rename and convert the amount, add the currency, drop the flag. */
    MigrationPlan plan() {
        return MigrationPlan.builder()
                .from(ProcessDefinitionSpec.ofVersionTag(OrderProcessReleases.KEY, "1"))
                .to(ProcessDefinitionSpec.latest(OrderProcessReleases.KEY))
                .step(ModelStep.mapEqualActivities())
                .step(VariableStep.renameAndConvert(
                        "amount",
                        "totalAmount",
                        v -> Variables.doubleValue(Double.valueOf(v.getValue().toString()))))
                .step(VariableStep.constant("currency", Variables.stringValue("EUR")))
                .step(VariableDeleteStep.delete("legacyFlag"))
                .build();
    }

    /** Runs the plan against the running orders and rolls everything back; nothing changes. */
    public MigrationReport dryRun() {
        return new Migrator(processEngine).dryRun(plan());
    }

    /** Migrates the running orders; the first order that cannot be migrated stops the run. */
    public MigrationReport migrate() {
        return new Migrator(processEngine).migrate(plan());
    }
}
