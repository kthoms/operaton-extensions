/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/Migrator.java (Apache-2.0)
 * Changes: adapted to org.operaton, Lombok and the stream pipeline replaced; every instance is migrated in one transaction (all steps or none); a dry run executes the steps and rolls back; plan validation; a report instead of void; failures are reported and by default abort. requires-new transaction, paged and ordered instance reads, suspended instances reported as skipped.
 */
package io.github.kthoms.operaton.plugin.processmigration;

import io.github.kthoms.operaton.plugin.processmigration.plan.MigrationPlan;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.Step;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.StepExecutionContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.operaton.bpm.engine.BadUserRequestException;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plans, validates and runs the migration of the active process instances of one definition to another.
 *
 * <p>{@link #dryRun} resolves both definitions, validates every step, then runs the steps for every
 * instance inside a transaction that is rolled back, so the engine's own validation of each instance and
 * the variable steps are exercised for real while nothing changes. {@link #migrate} does the same and
 * commits, one transaction per instance. Do not run a migration while other nodes start or change
 * instances of the source definition.
 *
 * <p>A dry run is a real execution that is rolled back: what the steps do inside the database
 * transaction is undone, but execution listeners, input/output mappings and history event handlers that
 * call external systems run for real. {@link MigrationPlan#isSkipCustomListeners()} and
 * {@link MigrationPlan#isSkipIoMappings()} switch the first two off.
 *
 * <p>Every instance runs in its own new transaction, also when the caller is inside a transaction: a
 * failing instance or a dry run never marks the caller's transaction rollback-only, and instances that
 * were migrated stay migrated when the caller's transaction rolls back later. The class holds settings
 * set by its fluent methods and is not thread-safe: configure it, then use it from one thread.
 *
 * <p>Uses {@link ProcessEngineConfigurationImpl} and {@code CommandExecutor}, internal engine API.
 */
public class Migrator {

    private static final Logger LOG = LoggerFactory.getLogger(Migrator.class);

    private final ProcessEngine processEngine;
    private static final int DEFAULT_PAGE_SIZE = 500;

    private boolean continueOnError;
    private int pageSize = DEFAULT_PAGE_SIZE;

    public Migrator(ProcessEngine processEngine) {
        this.processEngine = Objects.requireNonNull(processEngine, "processEngine");
    }

    /**
     * Keep migrating the remaining instances when one fails; the failures are in the report and logged
     * as errors. The default aborts with a {@link MigrationFailedException} at the first failure.
     */
    public Migrator continueOnError() {
        this.continueOnError = true;
        return this;
    }

    /**
     * How many instances are read from the database at once (default {@value #DEFAULT_PAGE_SIZE}); the
     * instances are processed in the order of their ids.
     *
     * @throws IllegalArgumentException when {@code pageSize} is not positive
     */
    public Migrator pageSize(int pageSize) {
        if (pageSize < 1) {
            throw new IllegalArgumentException("pageSize must be positive, but is " + pageSize);
        }
        this.pageSize = pageSize;
        return this;
    }

    /**
     * Runs the plan against every active instance of the source definition and rolls everything back.
     * Never throws for a failing instance or an invalid plan: the report holds them.
     *
     * @throws ProcessMigrationException when a definition cannot be resolved
     */
    public MigrationReport dryRun(MigrationPlan plan) {
        return run(plan, true);
    }

    /**
     * Migrates every active instance of the source definition.
     *
     * @throws MigrationFailedException   when an instance fails and {@link #continueOnError()} is not set
     * @throws ProcessMigrationException  when a definition cannot be resolved or the plan is invalid
     */
    public MigrationReport migrate(MigrationPlan plan) {
        return run(plan, false);
    }

    private MigrationReport run(MigrationPlan plan, boolean dryRun) {
        Objects.requireNonNull(plan, "plan");
        MigrationReport.Mode mode = dryRun ? MigrationReport.Mode.DRY_RUN : MigrationReport.Mode.EXECUTED;
        ProcessDefinitionFinder finder = new ProcessDefinitionFinder(processEngine.getRepositoryService());
        ProcessDefinition source = finder.find(plan.getFrom());
        ProcessDefinition target = finder.find(plan.getTo());
        if (source.getId().equals(target.getId())) {
            throw new ProcessMigrationException("source and target are the same process definition " + source.getId());
        }
        ConcurrentMap<Object, Object> runCache = new ConcurrentHashMap<>();

        List<String> planErrors = validate(plan, source, target, runCache);
        if (!planErrors.isEmpty()) {
            if (!dryRun) {
                throw new ProcessMigrationException("the migration plan is invalid: " + String.join("; ", planErrors));
            }
            return new MigrationReport(mode, source.getId(), target.getId(), planErrors, List.of());
        }

        CommandExecutor commandExecutor = commandExecutor();
        long active =
                inOwnTransaction(commandExecutor, () -> instances(source, true).count());
        LOG.info(
                "{} {} active process instance(s) from {} to {}",
                dryRun ? "dry run for" : "migrating",
                active,
                source.getId(),
                target.getId());

        List<InstanceReport> reports = new ArrayList<>();
        // Instances that are migrated leave the source definition, so the next page starts after those
        // that stayed (a dry run, a failure); the order by id is stable between the reads.
        int offset = 0;
        while (true) {
            List<ProcessInstance> page = page(commandExecutor, source, true, offset);
            if (page.isEmpty()) {
                break;
            }
            for (ProcessInstance instance : page) {
                String instanceId = instance.getId();
                StepExecutionContext context = new StepExecutionContext(
                        processEngine,
                        source.getId(),
                        target.getId(),
                        instanceId,
                        runCache,
                        plan.isSkipCustomListeners(),
                        plan.isSkipIoMappings());
                Outcome outcome = migrateInstance(commandExecutor, plan, context, dryRun);
                InstanceReport report = outcome.report();
                reports.add(report);
                if (report.status() != InstanceReport.Status.MIGRATED) {
                    offset++;
                }
                if (report.status() == InstanceReport.Status.FAILED && !dryRun && !continueOnError) {
                    MigrationReport partial =
                            new MigrationReport(mode, source.getId(), target.getId(), List.of(), reports);
                    throw new MigrationFailedException(
                            "migration of process instance " + instanceId + " failed, it is unchanged: "
                                    + report.reason(),
                            outcome.error(),
                            partial);
                }
            }
        }
        int skipped = 0;
        for (int skippedOffset = 0; ; ) {
            List<ProcessInstance> page = page(commandExecutor, source, false, skippedOffset);
            if (page.isEmpty()) {
                break;
            }
            for (ProcessInstance instance : page) {
                reports.add(new InstanceReport(
                        instance.getId(),
                        InstanceReport.Status.SKIPPED,
                        List.of(),
                        "the process instance is suspended; activate it and run the migration again"));
                skipped++;
            }
            skippedOffset += page.size();
        }
        MigrationReport report = new MigrationReport(mode, source.getId(), target.getId(), List.of(), reports);
        LOG.info(
                "{}: {} migrated, {} would migrate, {} failed, {} skipped (suspended)",
                dryRun ? "dry run" : "migration",
                report.count(InstanceReport.Status.MIGRATED),
                report.count(InstanceReport.Status.WOULD_MIGRATE),
                report.count(InstanceReport.Status.FAILED),
                skipped);
        return report;
    }

    private List<ProcessInstance> page(
            CommandExecutor commandExecutor, ProcessDefinition source, boolean active, int offset) {
        return inOwnTransaction(commandExecutor, () -> instances(source, active).listPage(offset, pageSize));
    }

    /**
     * Reads in a transaction of their own: inside the caller's transaction a query would be answered from
     * that transaction's session cache and not see the instances this run migrated meanwhile.
     */
    private static <T> T inOwnTransaction(CommandExecutor commandExecutor, java.util.function.Supplier<T> read) {
        return commandExecutor.execute(commandContext -> read.get());
    }

    /** The instances of the definition, active or suspended, in the order of their ids. */
    private ProcessInstanceQuery instances(ProcessDefinition source, boolean active) {
        ProcessInstanceQuery query =
                processEngine.getRuntimeService().createProcessInstanceQuery().processDefinitionId(source.getId());
        return (active ? query.active() : query.suspended())
                .orderByProcessInstanceId()
                .asc();
    }

    private List<String> validate(
            MigrationPlan plan,
            ProcessDefinition source,
            ProcessDefinition target,
            ConcurrentMap<Object, Object> runCache) {
        List<String> errors = new ArrayList<>();
        StepExecutionContext context =
                new StepExecutionContext(processEngine, source.getId(), target.getId(), null, runCache);
        for (Step step : plan.getSteps()) {
            try {
                step.validate(context);
            } catch (RuntimeException e) {
                LOG.error("step {} rejected the plan", step, e);
                errors.add(step + ": " + e.getMessage());
            }
        }
        return errors;
    }

    private Outcome migrateInstance(
            CommandExecutor commandExecutor, MigrationPlan plan, StepExecutionContext context, boolean dryRun) {
        String instanceId = context.getProcessInstanceId();
        try {
            commandExecutor.execute(commandContext -> {
                for (Step step : plan.getSteps()) {
                    step.prepare(context);
                }
                for (Step step : plan.getSteps()) {
                    step.perform(context);
                }
                if (dryRun) {
                    // write the changes to the database first, so a dry run also meets what only the database
                    // refuses (a column length, a constraint); the rollback then undoes the flushed statements
                    commandContext.getDbEntityManager().flush();
                    throw new DryRunRollback();
                }
                return null;
            });
            return new Outcome(
                    new InstanceReport(instanceId, InstanceReport.Status.MIGRATED, context.getActions(), null), null);
        } catch (RuntimeException e) {
            if (causedByDryRun(e)) {
                return new Outcome(
                        new InstanceReport(instanceId, InstanceReport.Status.WOULD_MIGRATE, context.getActions(), null),
                        null);
            }
            LOG.error("process instance {} {} migrated", instanceId, dryRun ? "cannot be" : "could not be", e);
            return new Outcome(
                    new InstanceReport(instanceId, InstanceReport.Status.FAILED, context.getActions(), message(e)), e);
        }
    }

    /** Whether the exception is, or wraps (an interceptor may wrap it), the rollback of a dry run. */
    private static boolean causedByDryRun(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof DryRunRollback) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private CommandExecutor commandExecutor() {
        if (processEngine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl) {
            return impl.getCommandExecutorTxRequiresNew();
        }
        throw new ProcessMigrationException("the process engine configuration is not a ProcessEngineConfigurationImpl: "
                + processEngine.getProcessEngineConfiguration().getClass().getName());
    }

    private static String message(Throwable e) {
        return e.getClass().getSimpleName() + ": " + e.getMessage();
    }

    private record Outcome(InstanceReport report, RuntimeException error) {}

    /**
     * Aborts the transaction of a dry run after all steps ran. It is a {@link BadUserRequestException}
     * because the engine logs those at debug level when it closes the command context, whereas any other
     * exception is logged there at error level ({@code ENGINE-16004}, logger
     * {@code org.operaton.bpm.engine.context}); the engine has no rollback without an exception.
     */
    private static final class DryRunRollback extends BadUserRequestException {
        private static final long serialVersionUID = 1L;

        DryRunRollback() {
            super("dry run: rolled back");
        }
    }
}
