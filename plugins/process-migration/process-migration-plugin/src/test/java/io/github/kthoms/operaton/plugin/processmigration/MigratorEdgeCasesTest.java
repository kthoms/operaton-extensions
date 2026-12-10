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
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.model.bpmn.Bpmn;

/** Adversarial cases on a real embedded engine: task-variable strategies with 0 or 2 open tasks, null values, empty runs. */
class MigratorEdgeCasesTest {

    @RegisterExtension
    ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private ProcessEngine processEngine;
    private RuntimeService runtime;
    private TaskService tasks;

    @BeforeEach
    void deploy() {
        processEngine = engine.getProcessEngine();
        runtime = processEngine.getRuntimeService();
        tasks = processEngine.getTaskService();
    }

    private MigrationPlan.Builder plan() {
        return MigrationPlan.builder()
                .from(ProcessDefinitionSpec.ofVersion(Models.KEY, 1))
                .to(ProcessDefinitionSpec.ofVersion(Models.KEY, 2));
    }

    private String definitionVersionOf(ProcessInstance i) {
        String defId = runtime.createProcessInstanceQuery()
                .processInstanceId(i.getId())
                .singleResult()
                .getProcessDefinitionId();
        return String.valueOf(
                processEngine.getRepositoryService().getProcessDefinition(defId).getVersion());
    }

    private ProcessInstance startV1(Map<String, Object> vars) {
        String id = processEngine
                .getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey(Models.KEY)
                .processDefinitionVersion(1)
                .singleResult()
                .getId();
        return runtime.startProcessInstanceById(id, vars);
    }

    @Test
    void readingATaskVariableFromAnAbsentTaskIsSkippedNotFailed() {
        Models.deploy(engine, "order-v1", Models.orderV1("1"));
        Models.deploy(engine, "order-v2", Models.orderV2("2"));
        ProcessInstance instance = startV1(Map.of());

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.builder()
                                .readStrategy(new ReadTaskVariable("no-such-task"))
                                .sourceVariableName("note")
                                .targetVariableName("copy")
                                .build())
                        .build());

        assertThat(report.count(Status.MIGRATED)).isEqualTo(1);
        assertThat(report.hasFailures()).isFalse();
        assertThat(definitionVersionOf(instance)).isEqualTo("2");
        assertThat(runtime.getVariable(instance.getId(), "copy")).isNull();
    }

    @Test
    void aTaskVariableStrategyWithTwoOpenTasksFailsAndRollsBackTheInstance() {
        // v1: parallel multi-instance user task "review" with two open tasks; v2: the same process plus a final task
        Models.deploy(
                engine,
                "multi-v1",
                Bpmn.createExecutableProcess(Models.KEY)
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("review")
                        .multiInstance()
                        .parallel()
                        .cardinality("2")
                        .multiInstanceDone()
                        .endEvent()
                        .done());
        Models.deploy(
                engine,
                "multi-v2",
                Bpmn.createExecutableProcess(Models.KEY)
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("review")
                        .multiInstance()
                        .parallel()
                        .cardinality("2")
                        .multiInstanceDone()
                        .userTask("after")
                        .endEvent()
                        .done());
        ProcessInstance instance = startV1(Map.of("amount", "1"));
        assertThat(tasks.createTaskQuery().processInstanceId(instance.getId()).list())
                .hasSize(2);
        MigrationPlan plan = plan().step(ModelStep.mapEqualActivities())
                .step(VariableStep.builder()
                        .readStrategy(new ReadTaskVariable("review"))
                        .writeStrategy(new WriteTaskVariable("review"))
                        .sourceVariableName("note")
                        .build())
                .build();

        assertThatThrownBy(() -> new Migrator(processEngine).migrate(plan))
                .isInstanceOf(MigrationFailedException.class)
                .hasMessageContaining("2 open tasks")
                .hasMessageContaining("unambiguously");

        assertThat(definitionVersionOf(instance)).isEqualTo("1");
        assertThat(tasks.createTaskQuery().processInstanceId(instance.getId()).list())
                .hasSize(2);
    }

    @Test
    void deletingATaskVariableFromAnAbsentTaskIsANoOp() {
        Models.deploy(engine, "order-v1", Models.orderV1("1"));
        Models.deploy(engine, "order-v2", Models.orderV2("2"));
        ProcessInstance instance = startV1(Map.of());

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableDeleteStep.builder()
                                .deleteStrategy(new ReadTaskVariable("no-such-task"))
                                .variableName("note")
                                .build())
                        .build());

        assertThat(report.hasFailures()).isFalse();
        assertThat(definitionVersionOf(instance)).isEqualTo("2");
    }

    @Test
    void aNullVariableValueIsCarriedOverWithoutFailing() {
        Models.deploy(engine, "order-v1", Models.orderV1("1"));
        Models.deploy(engine, "order-v2", Models.orderV2("2"));
        java.util.Map<String, Object> vars = new java.util.HashMap<>();
        vars.put("maybe", null);
        ProcessInstance instance = startV1(vars);

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.rename("maybe", "renamed"))
                        .build());

        assertThat(report.hasFailures()).isFalse();
        org.operaton.bpm.engine.variable.value.TypedValue renamed =
                runtime.getVariableTyped(instance.getId(), "renamed");
        org.operaton.bpm.engine.variable.value.TypedValue old = runtime.getVariableTyped(instance.getId(), "maybe");
        assertThat(renamed).isNotNull();
        assertThat(renamed.getValue()).isNull();
        assertThat(old).isNull();
    }

    @Test
    void anEmptyRunMigratesNothingAndIsNotAFailure() {
        Models.deploy(engine, "order-v1", Models.orderV1("1"));
        Models.deploy(engine, "order-v2", Models.orderV2("2"));

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities()).build());

        assertThat(report.instances()).isEmpty();
        assertThat(report.hasFailures()).isFalse();
    }

    @Test
    void aSecondRunAfterASuccessfulMigrationFindsNothingToDo() {
        Models.deploy(engine, "order-v1", Models.orderV1("1"));
        Models.deploy(engine, "order-v2", Models.orderV2("2"));
        ProcessInstance instance = startV1(Map.of("amount", "3"));
        MigrationPlan plan = plan().step(ModelStep.mapEqualActivities())
                .step(VariableStep.convert("amount", v -> Variables.longValue(Long.valueOf((String) v.getValue()))))
                .build();

        assertThat(new Migrator(processEngine).migrate(plan).count(Status.MIGRATED))
                .isEqualTo(1);
        MigrationReport second = new Migrator(processEngine).migrate(plan);

        assertThat(second.instances()).isEmpty();
        assertThat(runtime.getVariable(instance.getId(), "amount")).isEqualTo(3L);
    }
}
