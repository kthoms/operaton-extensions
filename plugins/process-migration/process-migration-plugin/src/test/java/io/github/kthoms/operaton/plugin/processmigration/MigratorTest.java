/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.processmigration.InstanceReport.Status;
import io.github.kthoms.operaton.plugin.processmigration.plan.MigrationPlan;
import io.github.kthoms.operaton.plugin.processmigration.plan.ProcessDefinitionSpec;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.Step;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.model.ModelStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableDeleteStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.ReadTaskVariable;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.strategy.WriteTaskVariable;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Runs the migrator against a real embedded engine with two deployed versions of one process. */
class MigratorTest {

    @RegisterExtension
    ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private ProcessEngine processEngine;
    private RuntimeService runtime;
    private TaskService tasks;
    private ProcessDefinition v1;
    private ProcessDefinition v2;

    @BeforeEach
    void deployTwoVersions() {
        processEngine = engine.getProcessEngine();
        runtime = processEngine.getRuntimeService();
        tasks = processEngine.getTaskService();
        Models.deploy(engine, "order-v1", Models.orderV1("1"));
        v1 = definition(1);
        Models.deploy(engine, "order-v2", Models.orderV2("2"));
        v2 = definition(2);
    }

    private ProcessDefinition definition(int version) {
        return processEngine
                .getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey(Models.KEY)
                .processDefinitionVersion(version)
                .singleResult();
    }

    private MigrationPlan.Builder plan() {
        return MigrationPlan.builder()
                .from(ProcessDefinitionSpec.ofVersion(Models.KEY, 1))
                .to(ProcessDefinitionSpec.ofVersion(Models.KEY, 2));
    }

    private ProcessInstance start(Map<String, Object> variables) {
        return runtime.startProcessInstanceById(v1.getId(), "bk-" + System.nanoTime(), variables);
    }

    private String definitionIdOf(ProcessInstance instance) {
        return runtime.createProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getProcessDefinitionId();
    }

    @Test
    void migratesAllActiveInstancesAndKeepsTheirWaitStateAndVariables() {
        ProcessInstance a = start(Map.of("customer", "alice"));
        ProcessInstance b = start(Map.of("customer", "bob"));

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities()).build());

        assertThat(report.mode()).isEqualTo(MigrationReport.Mode.EXECUTED);
        assertThat(report.sourceProcessDefinitionId()).isEqualTo(v1.getId());
        assertThat(report.targetProcessDefinitionId()).isEqualTo(v2.getId());
        assertThat(report.count(Status.MIGRATED)).isEqualTo(2);
        assertThat(report.hasFailures()).isFalse();
        assertThat(definitionIdOf(a)).isEqualTo(v2.getId());
        assertThat(definitionIdOf(b)).isEqualTo(v2.getId());
        assertThat(tasks.createTaskQuery()
                        .processInstanceId(a.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("approve");
        assertThat(runtime.getVariable(a.getId(), "customer")).isEqualTo("alice");
        // the migrated instance runs on in the new model: completing "approve" reaches the new task "ship"
        tasks.complete(tasks.createTaskQuery()
                .processInstanceId(a.getId())
                .singleResult()
                .getId());
        assertThat(tasks.createTaskQuery()
                        .processInstanceId(a.getId())
                        .singleResult()
                        .getTaskDefinitionKey())
                .isEqualTo("ship");
    }

    @Test
    void doesNotTouchInstancesOfOtherDefinitionsOrSuspendedInstances() {
        ProcessInstance active = start(Map.of());
        ProcessInstance suspended = start(Map.of());
        runtime.suspendProcessInstanceById(suspended.getId());

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities()).build());

        assertThat(report.instances())
                .extracting(InstanceReport::processInstanceId, InstanceReport::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(active.getId(), Status.MIGRATED),
                        org.assertj.core.groups.Tuple.tuple(suspended.getId(), Status.SKIPPED));
        assertThat(report.instances().get(1).reason()).contains("suspended");
        assertThat(report.hasFailures()).isFalse();
        assertThat(report.toText())
                .contains("SKIPPED: the process instance is suspended")
                .contains("1 skipped");
        assertThat(definitionIdOf(suspended)).isEqualTo(v1.getId());
    }

    @Test
    void renamesAndConvertsVariablesAndReportsWithoutValues() {
        ProcessInstance instance = start(Map.of("amount", "12.50", "obsolete", "x"));

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.renameAndConvert(
                                "amount",
                                "totalAmount",
                                v -> Variables.doubleValue(Double.valueOf((String) v.getValue()))))
                        .step(VariableStep.constant("schemaVersion", Variables.integerValue(2)))
                        .step(VariableDeleteStep.delete("obsolete"))
                        .build());

        assertThat(runtime.getVariableTyped(instance.getId(), "totalAmount").getValue())
                .isEqualTo(12.5);
        assertThat(runtime.getVariable(instance.getId(), "amount")).isNull();
        assertThat(runtime.getVariable(instance.getId(), "schemaVersion")).isEqualTo(2);
        assertThat(runtime.getVariable(instance.getId(), "obsolete")).isNull();
        assertThat(report.instances().get(0).actions())
                .containsExactly(
                        "migrated to " + v2.getId(),
                        "variable 'amount' (string) -> 'totalAmount' (double)",
                        "variable 'schemaVersion' (integer) -> 'schemaVersion' (integer)",
                        "variable 'obsolete' deleted");
        assertThat(report.toText()).doesNotContain("12.50").contains("1 migrated");
    }

    @Test
    void variableStepsMayRunBeforeTheModelStep() {
        ProcessInstance instance = start(Map.of("amount", "7"));

        new Migrator(processEngine)
                .migrate(plan().step(VariableStep.convert(
                                "amount", v -> Variables.longValue(Long.valueOf((String) v.getValue()))))
                        .step(ModelStep.mapEqualActivities())
                        .build());

        assertThat(runtime.getVariableTyped(instance.getId(), "amount").getValue())
                .isEqualTo(7L);
        assertThat(definitionIdOf(instance)).isEqualTo(v2.getId());
    }

    @Test
    void skipsAnAbsentSourceVariableAndSaysSo() {
        start(Map.of());

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.rename("missing", "other"))
                        .build());

        assertThat(report.instances().get(0).actions()).contains("variable 'missing' not present, skipped");
    }

    @Test
    void movesTaskVariables() {
        ProcessInstance instance = start(Map.of());
        Task task = tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult();
        tasks.setVariableLocal(task.getId(), "note", "check twice");

        new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.builder()
                                .readStrategy(new ReadTaskVariable("approve"))
                                .writeStrategy(new WriteTaskVariable("approve"))
                                .sourceVariableName("note")
                                .targetVariableName("comment")
                                .build())
                        .build());

        Task migrated =
                tasks.createTaskQuery().processInstanceId(instance.getId()).singleResult();
        assertThat(tasks.getVariableLocal(migrated.getId(), "comment")).isEqualTo("check twice");
        assertThat(tasks.getVariableLocal(migrated.getId(), "note")).isNull();
    }

    @Test
    void dryRunReportsWhatWouldHappenAndChangesNothing() {
        ProcessInstance a = start(Map.of("amount", "12.50"));
        ProcessInstance b = start(Map.of("amount", "99"));

        MigrationReport report = new Migrator(processEngine)
                .dryRun(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.renameAndConvert(
                                "amount",
                                "totalAmount",
                                v -> Variables.doubleValue(Double.valueOf((String) v.getValue()))))
                        .build());

        assertThat(report.mode()).isEqualTo(MigrationReport.Mode.DRY_RUN);
        assertThat(report.count(Status.WOULD_MIGRATE)).isEqualTo(2);
        assertThat(report.count(Status.MIGRATED)).isZero();
        assertThat(report.instances().get(0).actions())
                .contains("migrated to " + v2.getId(), "variable 'amount' (string) -> 'totalAmount' (double)");
        for (ProcessInstance instance : new ProcessInstance[] {a, b}) {
            assertThat(definitionIdOf(instance)).isEqualTo(v1.getId());
            assertThat(runtime.getVariable(instance.getId(), "amount")).isNotNull();
            assertThat(runtime.getVariable(instance.getId(), "totalAmount")).isNull();
        }
    }

    @Test
    void dryRunReportsWhatOnlyTheDatabaseRefuses() {
        ProcessInstance instance = start(Map.of("amount", "5"));
        // a variable name longer than the NAME_ column (255): no step refuses it, only the insert does
        String tooLong = "n".repeat(300);

        MigrationReport report = new Migrator(processEngine)
                .dryRun(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.rename("amount", tooLong))
                        .build());

        assertThat(report.instances()).singleElement().satisfies(i -> {
            assertThat(i.processInstanceId()).isEqualTo(instance.getId());
            assertThat(i.status()).isEqualTo(Status.FAILED);
        });
        assertThat(definitionIdOf(instance)).isEqualTo(v1.getId());
        assertThat(runtime.getVariable(instance.getId(), "amount")).isEqualTo("5");
    }

    @Test
    void dryRunReportsAConversionThatWouldFail() {
        ProcessInstance good = start(Map.of("amount", "5"));
        ProcessInstance bad = start(Map.of("amount", "five"));

        MigrationReport report = new Migrator(processEngine)
                .dryRun(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.convert(
                                "amount", v -> Variables.longValue(Long.valueOf((String) v.getValue()))))
                        .build());

        assertThat(report.hasFailures()).isTrue();
        assertThat(report.instances())
                .filteredOn(i -> i.status() == Status.FAILED)
                .singleElement()
                .satisfies(i -> {
                    assertThat(i.processInstanceId()).isEqualTo(bad.getId());
                    assertThat(i.reason()).contains("NumberFormatException");
                });
        assertThat(report.instances())
                .filteredOn(i -> i.status() == Status.WOULD_MIGRATE)
                .extracting(InstanceReport::processInstanceId)
                .containsExactly(good.getId());
        assertThat(report.toText()).contains("ERROR: NumberFormatException").contains("1 failed");
    }

    @Test
    void aFailingStepRollsBackTheWholeInstanceIncludingTheModelStep() {
        ProcessInstance instance = start(Map.of("amount", "five"));
        MigrationPlan plan = plan().step(ModelStep.mapEqualActivities())
                .step(VariableStep.convert("amount", v -> Variables.longValue(Long.valueOf((String) v.getValue()))))
                .build();

        assertThatThrownBy(() -> new Migrator(processEngine).migrate(plan))
                .isInstanceOf(MigrationFailedException.class)
                .hasMessageContaining(instance.getId())
                .hasMessageContaining("NumberFormatException")
                .satisfies(e -> {
                    MigrationReport report = ((MigrationFailedException) e).getReport();
                    assertThat(report.mode()).isEqualTo(MigrationReport.Mode.EXECUTED);
                    assertThat(report.count(Status.FAILED)).isEqualTo(1);
                });

        assertThat(definitionIdOf(instance)).isEqualTo(v1.getId());
        assertThat(runtime.getVariable(instance.getId(), "amount")).isEqualTo("five");
    }

    @Test
    void abortKeepsEarlierInstancesMigratedAndContinueOnErrorMigratesTheRest() {
        // instances waiting in "legacy-review" cannot be mapped: this definition pair is v1-with-legacy -> v2
        Models.deploy(engine, "legacy", Models.orderV1WithLegacyBranch());
        ProcessDefinition legacy = definition(3);
        Models.deploy(engine, "target", Models.orderV2("4"));
        ProcessDefinition target = definition(4);
        ProcessInstance ok1 = runtime.startProcessInstanceById(legacy.getId(), Map.of("legacy", false));
        ProcessInstance stuck = runtime.startProcessInstanceById(legacy.getId(), Map.of("legacy", true));
        ProcessInstance ok2 = runtime.startProcessInstanceById(legacy.getId(), Map.of("legacy", false));
        MigrationPlan plan = MigrationPlan.builder()
                .from(ProcessDefinitionSpec.ofVersion(Models.KEY, 3))
                .to(ProcessDefinitionSpec.ofVersion(Models.KEY, 4))
                .step(ModelStep.mapEqualActivities())
                .build();

        MigrationReport dry = new Migrator(processEngine).dryRun(plan);
        assertThat(dry.count(Status.WOULD_MIGRATE)).isEqualTo(2);
        assertThat(dry.count(Status.FAILED)).isEqualTo(1);

        MigrationReport report = new Migrator(processEngine).continueOnError().migrate(plan);

        assertThat(report.count(Status.MIGRATED)).isEqualTo(2);
        assertThat(report.count(Status.FAILED)).isEqualTo(1);
        assertThat(definitionIdOf(ok1)).isEqualTo(target.getId());
        assertThat(definitionIdOf(ok2)).isEqualTo(target.getId());
        assertThat(definitionIdOf(stuck)).isEqualTo(legacy.getId());

        // abort mode: the stuck instance is the only one left, it fails the run loudly
        assertThatThrownBy(() -> new Migrator(processEngine).migrate(plan))
                .isInstanceOf(MigrationFailedException.class)
                .hasMessageContaining(stuck.getId());
    }

    @Test
    void anInvalidEnginePlanIsAPlanErrorInTheDryRunAndAnExceptionInTheMigration() {
        start(Map.of());
        MigrationPlan plan = plan().step(ModelStep.using(b -> b.mapActivities("approve", "does-not-exist")))
                .build();

        MigrationReport dry = new Migrator(processEngine).dryRun(plan);
        assertThat(dry.planErrors()).singleElement().asString().contains("does-not-exist");
        assertThat(dry.instances()).isEmpty();
        assertThat(dry.hasFailures()).isTrue();

        assertThatThrownBy(() -> new Migrator(processEngine).migrate(plan))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("the migration plan is invalid")
                .hasMessageContaining("does-not-exist");
    }

    @Test
    void failsWhenADefinitionCannotBeResolvedOrSourceEqualsTarget() {
        assertThatThrownBy(() -> new Migrator(processEngine)
                        .migrate(MigrationPlan.builder()
                                .from(ProcessDefinitionSpec.ofVersion(Models.KEY, 1))
                                .to(ProcessDefinitionSpec.ofVersion(Models.KEY, 7))
                                .step(ModelStep.mapEqualActivities())
                                .build()))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("version=7");
        assertThatThrownBy(() -> new Migrator(processEngine)
                        .migrate(MigrationPlan.builder()
                                .from(ProcessDefinitionSpec.ofVersion(Models.KEY, 1))
                                .to(ProcessDefinitionSpec.ofVersion(Models.KEY, 1))
                                .step(ModelStep.mapEqualActivities())
                                .build()))
                .isInstanceOf(ProcessMigrationException.class)
                .hasMessageContaining("same process definition");
    }

    @Test
    void aPlanNeedsExactlyOneModelStep() {
        assertThatThrownBy(() -> plan().build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan().step(ModelStep.mapEqualActivities())
                        .step(ModelStep.mapEqualActivities())
                        .build())
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> plan().step(VariableDeleteStep.delete("x")).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ModelStep");
    }

    @Test
    void aConversionReturningNullFailsTheInstance() {
        ProcessInstance instance = start(Map.of("amount", "1"));
        Step bad = VariableStep.convert("amount", v -> null);

        assertThatThrownBy(() -> new Migrator(processEngine)
                        .migrate(plan().step(ModelStep.mapEqualActivities())
                                .step(bad)
                                .build()))
                .isInstanceOf(MigrationFailedException.class)
                .hasMessageContaining("returned null");
        assertThat(definitionIdOf(instance)).isEqualTo(v1.getId());
    }

    @Test
    void writingATaskVariableToAMissingTaskFailsInsteadOfDroppingTheValue() {
        ProcessInstance instance = start(Map.of("amount", "1"));
        MigrationPlan plan = plan().step(ModelStep.mapEqualActivities())
                .step(VariableStep.builder()
                        .writeStrategy(new WriteTaskVariable("no-such-task"))
                        .sourceVariableName("amount")
                        .build())
                .build();

        assertThatThrownBy(() -> new Migrator(processEngine).migrate(plan))
                .isInstanceOf(MigrationFailedException.class)
                .hasMessageContaining("no open task 'no-such-task'");
        assertThat(definitionIdOf(instance)).isEqualTo(v1.getId());
    }
}
