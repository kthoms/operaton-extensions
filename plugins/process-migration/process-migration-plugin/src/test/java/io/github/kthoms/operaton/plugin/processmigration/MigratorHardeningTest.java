/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.plugin.processmigration.InstanceReport.Status;
import io.github.kthoms.operaton.plugin.processmigration.plan.MigrationPlan;
import io.github.kthoms.operaton.plugin.processmigration.plan.ProcessDefinitionSpec;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.model.ModelStep;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.Conversion;
import io.github.kthoms.operaton.plugin.processmigration.plan.step.variable.VariableStep;
import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * Paging, requires-new transactions, a wrapped dry-run rollback, the dry-run log output, the listener and
 * IO-mapping options and non-deserialized object variables, each on a real embedded engine.
 */
class MigratorHardeningTest {

    /** Wraps every exception that leaves the command, like a translating interceptor would. */
    public static final class WrappingInterceptor extends CommandInterceptor {
        @Override
        public <T> T execute(Command<T> command) {
            try {
                return next.execute(command);
            } catch (ProcessEngineException e) {
                throw new ProcessEngineException("wrapped by an interceptor", e);
            }
        }
    }

    /** Counts how often the engine calls it. */
    public static final class Probe implements ExecutionListener {
        static final AtomicInteger CALLS = new AtomicInteger();

        @Override
        public void notify(DelegateExecution execution) {
            CALLS.incrementAndGet();
        }
    }

    @RegisterExtension
    ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurationResource("operaton-hardening.cfg.xml")
            .randomEngineName()
            .closeEngineAfterEachTest();

    private ProcessEngine processEngine;
    private RuntimeService runtime;
    private ProcessDefinition v1;

    @BeforeEach
    void deploy() {
        Probe.CALLS.set(0);
        processEngine = engine.getProcessEngine();
        runtime = processEngine.getRuntimeService();
    }

    private void deployVersions(BpmnModelInstance first, BpmnModelInstance second) {
        Models.deploy(engine, "order-v1", first);
        v1 = definition(1);
        Models.deploy(engine, "order-v2", second);
    }

    private ProcessDefinition definition(int version) {
        return processEngine
                .getRepositoryService()
                .createProcessDefinitionQuery()
                .processDefinitionKey(Models.KEY)
                .processDefinitionVersion(version)
                .singleResult();
    }

    private static ModelStep mapIntoTheScope() {
        return ModelStep.using(b -> b.mapActivities("approve", "approve"));
    }

    private MigrationPlan.Builder plan() {
        return MigrationPlan.builder()
                .from(ProcessDefinitionSpec.ofVersion(Models.KEY, 1))
                .to(ProcessDefinitionSpec.ofVersion(Models.KEY, 2));
    }

    private ProcessInstance start(Map<String, Object> variables) {
        return runtime.startProcessInstanceById(v1.getId(), variables);
    }

    private int versionOf(ProcessInstance instance) {
        String definitionId = runtime.createProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getProcessDefinitionId();
        return processEngine
                .getRepositoryService()
                .getProcessDefinition(definitionId)
                .getVersion();
    }

    private static Conversion toLong() {
        return v -> Variables.longValue(Long.valueOf((String) v.getValue()));
    }

    // ---- paging ----

    @Test
    void pagesThroughAllInstancesInIdOrderAndSkipsNoneWhenSomeStayBehind() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        List<ProcessInstance> started = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            // instances 1 and 4 and 5 cannot be converted and stay in version 1
            started.add(start(Map.of("n", (i == 1 || i == 4 || i == 5) ? "x" : String.valueOf(i))));
        }

        MigrationReport report = new Migrator(processEngine)
                .pageSize(2)
                .continueOnError()
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.convert("n", toLong()))
                        .build());

        assertThat(report.instances()).hasSize(7);
        assertThat(report.instances())
                .extracting(InstanceReport::processInstanceId)
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(
                        started.stream().map(ProcessInstance::getId).toList())
                .isSorted();
        assertThat(report.count(Status.MIGRATED)).isEqualTo(4);
        assertThat(report.count(Status.FAILED)).isEqualTo(3);
        assertThat(started.stream().filter(i -> versionOf(i) == 2).count()).isEqualTo(4);
    }

    @Test
    void aDryRunPagesThroughAllInstancesToo() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        for (int i = 0; i < 5; i++) {
            start(Map.of());
        }

        MigrationReport report = new Migrator(processEngine)
                .pageSize(2)
                .dryRun(plan().step(ModelStep.mapEqualActivities()).build());

        assertThat(report.count(Status.WOULD_MIGRATE)).isEqualTo(5);
        assertThat(report.instances())
                .extracting(InstanceReport::processInstanceId)
                .doesNotHaveDuplicates()
                .isSorted();
    }

    @Test
    void aPageSizeBelowOneIsRejected() {
        assertThatThrownBy(() -> new Migrator(processEngine).pageSize(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pageSize");
    }

    // ---- transactions ----

    @Test
    void migratedInstancesStayMigratedWhenTheCallersTransactionRollsBackLater() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        ProcessInstance a = start(Map.of());
        ProcessEngineConfigurationImpl config =
                (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration();

        assertThatThrownBy(() -> config.getCommandExecutorTxRequired().execute(commandContext -> {
                    new Migrator(processEngine)
                            .migrate(plan().step(ModelStep.mapEqualActivities()).build());
                    throw new IllegalStateException("the caller's transaction fails afterwards");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(versionOf(a)).isEqualTo(2);
    }

    @Test
    void aDryRunInsideACallersTransactionChangesNothingAndLeavesTheCallerCommittable() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        ProcessInstance a = start(Map.of("n", "1"));
        ProcessInstance bad = start(Map.of("n", "x"));
        ProcessEngineConfigurationImpl config =
                (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration();
        List<MigrationReport> reports = new ArrayList<>();

        config.getCommandExecutorTxRequired().execute(commandContext -> {
            reports.add(new Migrator(processEngine)
                    .dryRun(plan().step(ModelStep.mapEqualActivities())
                            .step(VariableStep.convert("n", toLong()))
                            .build()));
            return null;
        });

        assertThat(reports.get(0).count(Status.WOULD_MIGRATE)).isEqualTo(1);
        assertThat(reports.get(0).count(Status.FAILED)).isEqualTo(1);
        assertThat(versionOf(a)).isEqualTo(1);
        assertThat(versionOf(bad)).isEqualTo(1);
        assertThat(runtime.getVariable(a.getId(), "n")).isEqualTo("1");
    }

    @Test
    void aWrappedDryRunRollbackIsStillADryRunOutcome() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        start(Map.of());

        MigrationReport report = new Migrator(processEngine)
                .dryRun(plan().step(ModelStep.mapEqualActivities()).build());

        assertThat(report.count(Status.WOULD_MIGRATE)).isEqualTo(1);
        assertThat(report.hasFailures()).isFalse();
    }

    // ---- dry-run log output ----

    @Test
    void aDryRunDoesNotLogAnErrorForTheRollback() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        start(Map.of());
        start(Map.of());
        Logger contextLogger = (Logger) org.slf4j.LoggerFactory.getLogger("org.operaton.bpm.engine.context");
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        contextLogger.addAppender(appender);
        try {
            new Migrator(processEngine)
                    .dryRun(plan().step(ModelStep.mapEqualActivities()).build());
        } finally {
            contextLogger.detachAppender(appender);
        }

        assertThat(appender.list)
                .filteredOn(e -> e.getLevel().isGreaterOrEqual(Level.WARN))
                .isEmpty();
    }

    // ---- listeners and IO mappings ----

    private static BpmnModelInstance orderV2InAnEmbeddedSubProcess() {
        return Bpmn.createExecutableProcess(Models.KEY)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .subProcess("scope")
                .operatonExecutionListenerClass("start", Probe.class.getName())
                .operatonInputParameter("mapped", "yes")
                .embeddedSubProcess()
                .startEvent()
                .userTask("approve")
                .endEvent()
                .subProcessDone()
                .endEvent()
                .done();
    }

    @Test
    void aDryRunFiresExecutionListenersUnlessThePlanSkipsThem() {
        deployVersions(Models.orderV1("1"), orderV2InAnEmbeddedSubProcess());
        start(Map.of());
        start(Map.of());
        MigrationPlan.Builder base = plan().step(mapIntoTheScope());

        new Migrator(processEngine).dryRun(base.build());
        assertThat(Probe.CALLS.get())
                .as("dry run without the option fires the listener for real")
                .isEqualTo(2);

        Probe.CALLS.set(0);
        MigrationReport skipping = new Migrator(processEngine)
                .dryRun(plan().step(mapIntoTheScope()).skipCustomListeners().build());
        assertThat(skipping.count(Status.WOULD_MIGRATE)).isEqualTo(2);
        assertThat(Probe.CALLS.get()).isZero();
    }

    @Test
    void theRealRunHonoursSkipCustomListenersAndSkipIoMappings() {
        deployVersions(Models.orderV1("1"), orderV2InAnEmbeddedSubProcess());
        ProcessInstance a = start(Map.of());

        new Migrator(processEngine)
                .migrate(plan().step(mapIntoTheScope())
                        .skipCustomListeners()
                        .skipIoMappings()
                        .build());

        assertThat(versionOf(a)).isEqualTo(2);
        assertThat(Probe.CALLS.get()).isZero();
        assertThat(runtime.createVariableInstanceQuery().variableName("mapped").count())
                .isZero();
    }

    @Test
    void withoutTheOptionsTheRealRunFiresListenersAndAppliesIoMappings() {
        deployVersions(Models.orderV1("1"), orderV2InAnEmbeddedSubProcess());
        ProcessInstance a = start(Map.of());

        new Migrator(processEngine).migrate(plan().step(mapIntoTheScope()).build());

        assertThat(versionOf(a)).isEqualTo(2);
        assertThat(Probe.CALLS.get()).isEqualTo(1);
        assertThat(runtime.createVariableInstanceQuery().variableName("mapped").count())
                .isEqualTo(1);
    }

    // ---- variables ----

    @Test
    void anObjectVariableWhoseClassIsMissingStillMovesAsSerializedBytes() throws Exception {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        assertThat(((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration())
                        .isJavaSerializationFormatEnabled())
                .as("engine config")
                .isTrue();
        String missingType = "java.util.ArrayLisx";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new ArrayList<>(List.of("a")));
        }
        byte[] data = new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1)
                .replace("java.util.ArrayList", missingType)
                .getBytes(StandardCharsets.ISO_8859_1);
        String serialized = Base64.getEncoder().encodeToString(data);
        ProcessInstance a = start(Map.of());
        runtime.setVariable(
                a.getId(),
                "obj",
                Variables.serializedObjectValue(serialized)
                        .serializationDataFormat(Variables.SerializationDataFormats.JAVA)
                        .objectTypeName(missingType)
                        .create());

        MigrationReport report = new Migrator(processEngine)
                .migrate(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.rename("obj", "renamed"))
                        .build());

        assertThat(report.hasFailures()).as(report.toText()).isFalse();
        ObjectValue moved = runtime.getVariableTyped(a.getId(), "renamed", false);
        assertThat(moved.getValueSerialized()).isEqualTo(serialized);
        assertThat(moved.getObjectTypeName()).isEqualTo(missingType);
        assertThat(runtime.createVariableInstanceQuery().variableName("obj").count())
                .isZero();
    }

    @Test
    void aRequiredVariableStepFailsTheInstanceWhenTheVariableIsMissing() {
        deployVersions(Models.orderV1("1"), Models.orderV2("2"));
        ProcessInstance a = start(Map.of());

        MigrationReport report = new Migrator(processEngine)
                .dryRun(plan().step(ModelStep.mapEqualActivities())
                        .step(VariableStep.builder()
                                .sourceVariableName("amnount")
                                .required()
                                .build())
                        .build());

        assertThat(report.hasFailures()).isTrue();
        assertThat(report.instances().get(0).reason()).contains("'amnount' is required");
        assertThat(versionOf(a)).isEqualTo(1);
    }
}
