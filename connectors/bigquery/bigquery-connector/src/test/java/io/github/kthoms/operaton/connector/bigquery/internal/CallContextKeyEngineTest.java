/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * The class-level test of the job-derived idempotency key ({@link CallContext}), in a real embedded engine: one table
 * row per process shape that runs several calls in one job. For every row (i) the keys of one run are pairwise
 * distinct, and (ii) a run after the job failed (rolled back) produces the same sequence of keys; for the signal row
 * (iii) further waiting instances started between the runs (a fourth, and more: each new subscription can land
 * anywhere in the engine's hash order of receivers) leave the keys of the first three unchanged.
 */
class CallContextKeyEngineTest {

    /** What the sending tasks recorded: process instance, activity, key. */
    record Call(String processInstanceId, String activityId, String key) {}

    static final List<Call> CALLS = new ArrayList<>();
    static volatile boolean fail;

    /** The counter a registry owns in production; weak-keyed by command context, so sharing it between engines is harmless. */
    static final CallPasses PASSES = new CallPasses();

    /** A sending task: records the key the connector would use. */
    public static class Send implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            record(execution);
            Object n = execution.getVariable("n");
            execution.setVariable("n", n == null ? 1 : (Integer) n + 1);
        }
    }

    /** A task that sends twice. */
    public static class SendTwice implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            record(execution);
            record(execution);
        }
    }

    /**
     * The last element of the job: fails the job while {@link #fail} is set, when the transaction commits, so that the
     * calls queued after this element (the receivers of a signal throw) have run before.
     */
    public static class Boom implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            if (fail) {
                org.operaton.bpm.engine.impl.context.Context.getCommandContext()
                        .getTransactionContext()
                        .addTransactionListener(
                                org.operaton.bpm.engine.impl.cfg.TransactionState.COMMITTING, commandContext -> {
                                    throw new IllegalStateException("boom: the job fails after its calls");
                                });
            }
        }
    }

    private static void record(DelegateExecution execution) {
        String key = CallContext.of(execution, PASSES).idempotencyKey();
        assertThat(key).as("a key inside a job").isNotNull();
        synchronized (CALLS) {
            CALLS.add(new Call(execution.getProcessInstanceId(), execution.getCurrentActivityId(), key));
        }
    }

    private static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("bigquery-keys-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setJobExecutorActivate(false);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("row1.bpmn", row1())
                .addModelInstance("row2.bpmn", row2())
                .addModelInstance("row3.bpmn", row3())
                .addModelInstance("child.bpmn", child())
                .addModelInstance("row4.bpmn", row4())
                .addModelInstance("child-mi.bpmn", childWithMultiInstance())
                .addModelInstance("row5.bpmn", row5())
                .addModelInstance("receiver.bpmn", receiver())
                .addModelInstance("row6.bpmn", row6())
                .deploy();
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
    }

    @BeforeEach
    void reset() {
        CALLS.clear();
        fail = false;
    }

    // ------------------------------------------------------------------------------------------ the fixtures

    /** Row 1: a parallel multi-instance task, 3 items. */
    static BpmnModelInstance row1() {
        return Bpmn.createExecutableProcess("row1")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .operatonAsyncBefore()
                .serviceTask("send")
                .operatonClass(Send.class)
                .multiInstance()
                .parallel()
                .cardinality("3")
                .multiInstanceDone()
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    /** Row 2: a loop back through a gateway, 3 passes. */
    static BpmnModelInstance row2() {
        return Bpmn.createExecutableProcess("row2")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .operatonAsyncBefore()
                .serviceTask("send")
                .operatonClass(Send.class)
                .exclusiveGateway("gw")
                .condition("again", "${n < 3}")
                .connectTo("send")
                .moveToNode("gw")
                .condition("done", "${n >= 3}")
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    /** Row 3: a parallel multi-instance call activity whose child has a sending task that is not asynchronous. */
    static BpmnModelInstance row3() {
        return Bpmn.createExecutableProcess("row3")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .operatonAsyncBefore()
                .callActivity("call")
                .calledElement("child")
                .multiInstance()
                .parallel()
                .cardinality("3")
                .multiInstanceDone()
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    static BpmnModelInstance child() {
        return Bpmn.createExecutableProcess("child")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("send")
                .operatonClass(Send.class)
                .endEvent()
                .done();
    }

    /** Row 4: a called process with a parallel multi-instance task, itself called twice. */
    static BpmnModelInstance row4() {
        return Bpmn.createExecutableProcess("row4")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .operatonAsyncBefore()
                .callActivity("call")
                .calledElement("child-mi")
                .multiInstance()
                .sequential()
                .cardinality("2")
                .multiInstanceDone()
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    static BpmnModelInstance childWithMultiInstance() {
        return Bpmn.createExecutableProcess("child-mi")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("send")
                .operatonClass(Send.class)
                .multiInstance()
                .parallel()
                .cardinality("3")
                .multiInstanceDone()
                .endEvent()
                .done();
    }

    /** Row 5: an intermediate signal throw that continues waiting instances, which then send. */
    static BpmnModelInstance row5() {
        return Bpmn.createExecutableProcess("row5")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .operatonAsyncBefore()
                .intermediateThrowEvent("throw")
                .signal("go")
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    static BpmnModelInstance receiver() {
        return Bpmn.createExecutableProcess("receiver")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .intermediateCatchEvent("wait")
                .signal("go")
                .serviceTask("send")
                .operatonClass(Send.class)
                .endEvent()
                .done();
    }

    /** Row 6: a timer start event whose instance sends twice. */
    static BpmnModelInstance row6() {
        return Bpmn.createExecutableProcess("row6")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .timerWithDate("2020-01-01T00:00:00")
                .serviceTask("send")
                .operatonClass(SendTwice.class)
                .serviceTask("boom")
                .operatonClass(Boom.class)
                .endEvent()
                .done();
    }

    // ------------------------------------------------------------------------------------------ the table

    @Test
    void row1ParallelMultiInstanceTask() {
        assertKeys(jobOf(start("row1")), 3);
    }

    @Test
    void row2LoopBackThroughAGateway() {
        ProcessInstance instance = start("row2");
        Job job = jobOf(instance);
        // the plain case (the job's own instance, one level, no multi-instance) keeps the key of earlier versions
        assertThat(keys(assertKeys(job, 3)))
                .containsExactly(
                        "operaton-" + instance.getId() + "-" + job.getId() + "-send-1",
                        "operaton-" + instance.getId() + "-" + job.getId() + "-send-2",
                        "operaton-" + instance.getId() + "-" + job.getId() + "-send-3");
    }

    @Test
    void row3ParallelMultiInstanceCallActivity() {
        ProcessInstance instance = start("row3");
        Job job = jobOf(instance);
        assertThat(keys(assertKeys(job, 3)))
                .containsExactlyInAnyOrder(
                        "operaton:" + job.getId() + ":" + instance.getId() + ":row3#0/call/child/send:1",
                        "operaton:" + job.getId() + ":" + instance.getId() + ":row3#1/call/child/send:1",
                        "operaton:" + job.getId() + ":" + instance.getId() + ":row3#2/call/child/send:1");
    }

    @Test
    void row4CalledProcessWithAParallelMultiInstanceTaskCalledTwice() {
        assertKeys(jobOf(start("row4")), 6);
    }

    @Test
    void row5SignalThrowContinuingThreeWaitingInstances() {
        List<String> receivers = List.of(
                start("receiver").getId(),
                start("receiver").getId(),
                start("receiver").getId());
        Map<String, String> keys = keysByInstance(assertKeys(jobOf(start("row5")), 3));
        assertThat(keys).containsOnlyKeys(receivers);
    }

    @Test
    void row5FurtherWaitingInstancesBetweenTheRunsLeaveTheKeysOfTheFirstThree() {
        List<String> receivers = List.of(
                start("receiver").getId(),
                start("receiver").getId(),
                start("receiver").getId());
        Job job = jobOf(start("row5"));

        fail = true;
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("boom");
        Map<String, String> first = keysByInstance(snapshot());
        assertThat(first).containsOnlyKeys(receivers);
        assertThat(first.values()).doesNotHaveDuplicates();

        List<String> later = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            later.add(start("receiver").getId());
        }
        CALLS.clear();
        fail = false;
        engine.getManagementService().executeJob(job.getId());
        Map<String, String> second = keysByInstance(snapshot());

        List<String> all = new ArrayList<>(receivers);
        all.addAll(later);
        assertThat(second).containsOnlyKeys(all);
        assertThat(second.values()).doesNotHaveDuplicates();
        for (String receiver : receivers) {
            assertThat(second.get(receiver))
                    .as("the key of receiver " + receiver)
                    .isEqualTo(first.get(receiver));
        }
    }

    @Test
    void row6TimerStartEventWhoseInstanceSendsTwice() {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey("row6")
                .singleResult();
        // the instance is created by the job: anchored on its definition key, not on its (new every run) id
        assertThat(keys(assertKeys(job, 2)))
                .containsExactly(
                        "operaton:" + job.getId() + ":+row6:row6/send:1",
                        "operaton:" + job.getId() + ":+row6:row6/send:2");
    }

    // ------------------------------------------------------------------------------------------ helpers

    private static ProcessInstance start(String key) {
        return engine.getRuntimeService().startProcessInstanceByKey(key);
    }

    private static Job jobOf(ProcessInstance instance) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    /** Runs the job twice, failing the first run; checks (i) and (ii); returns the calls of the second run. */
    private static List<Call> assertKeys(Job job, int expectedCalls) {
        fail = true;
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("boom");
        List<Call> first = snapshot();
        assertThat(first).hasSize(expectedCalls);
        assertThat(keys(first)).as("(i) the keys of one run are distinct").doesNotHaveDuplicates();

        CALLS.clear();
        fail = false;
        engine.getManagementService().executeJob(job.getId());
        List<Call> second = snapshot();
        assertThat(keys(second)).as("(i) the keys of the retry are distinct").doesNotHaveDuplicates();
        assertThat(keys(second))
                .as("(ii) the retry sends the same keys in the same order")
                .isEqualTo(keys(first));
        return second;
    }

    private static List<Call> snapshot() {
        synchronized (CALLS) {
            return List.copyOf(CALLS);
        }
    }

    private static List<String> keys(List<Call> calls) {
        return calls.stream().map(Call::key).toList();
    }

    private static Map<String, String> keysByInstance(List<Call> calls) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Call call : calls) {
            assertThat(result.put(call.processInstanceId(), call.key()))
                    .as("one call per instance")
                    .isNull();
        }
        return result;
    }
}
