/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * The class-level check of the derived idempotency key (the create task's DocuSign transaction id), in a real embedded
 * engine. Every row runs in one job ({@code asyncBefore} on its first element) and ends with a task that fails the run:
 * (i) the keys of one run are pairwise distinct, (ii) the retry of the failed job derives the same keys in the same
 * order, (iii) for the signal, a fourth receiver that starts waiting between the runs leaves the keys of the first
 * three unchanged.
 */
class DocusignKeyDerivationTest extends AbstractEngineTest {

    private static final String RECORD = KeyProbe.Record.class.getName();
    private static final String FAIL = KeyProbe.Fail.class.getName();

    @BeforeEach
    void deployFixtures() {
        KeyProbe.reset();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance("mi-task.bpmn", miTask())
                .addModelInstance("loop.bpmn", loop())
                .addModelInstance("child-send.bpmn", childSend())
                .addModelInstance("mi-call.bpmn", miCall())
                .addModelInstance("child-mi.bpmn", childMi())
                .addModelInstance("call-twice.bpmn", callTwice())
                .addModelInstance("waiter.bpmn", waiter())
                .addModelInstance("thrower.bpmn", thrower())
                .addModelInstance("timer.bpmn", timerStart())
                .deploy();
    }

    @AfterEach
    void forget() {
        KeyProbe.reset();
    }

    // ------------------------------------------------------------------------------------------------ rows

    @Test
    void row1ParallelMultiInstanceTask() {
        distinctAndRepeatable(asyncJobOf("key-mi-task"), 3);
    }

    @Test
    void row2LoopBackViaAGateway() {
        distinctAndRepeatable(asyncJobOf("key-loop"), 3);
    }

    /** The plain case (the job's own instance, no loop counter, no call level) keeps the key of earlier versions. */
    @Test
    void row2ThePlainCaseKeepsTheKeyEarlierVersionsDerived() {
        Job job = asyncJobOf("key-loop");
        List<String> keys = run(job);
        String prefix = "operaton-" + job.getProcessInstanceId() + "-" + job.getId() + "-send-";
        assertThat(keys).containsExactly(prefix + 1, prefix + 2, prefix + 3);
    }

    @Test
    void row3ParallelMultiInstanceCallActivity() {
        distinctAndRepeatable(asyncJobOf("key-mi-call"), 3);
    }

    @Test
    void row4CalledProcessWithAMultiInstanceTaskCalledTwice() {
        distinctAndRepeatable(asyncJobOf("key-call-twice"), 6);
    }

    /** The key of a call in a called multi-instance process names both loop counters and the call activity. */
    @Test
    void row4TheKeyNamesTheCallLevelsAndTheirLoopCounters() {
        Job job = asyncJobOf("key-call-twice");
        List<String> keys = run(job);
        String prefix = "operaton:" + job.getId() + ":" + job.getProcessInstanceId() + ":key-call-twice#";
        assertThat(keys)
                .containsExactlyInAnyOrder(
                        prefix + "0/call/key-child-mi#0/send:1",
                        prefix + "0/call/key-child-mi#1/send:1",
                        prefix + "0/call/key-child-mi#2/send:1",
                        prefix + "1/call/key-child-mi#0/send:1",
                        prefix + "1/call/key-child-mi#1/send:1",
                        prefix + "1/call/key-child-mi#2/send:1");
    }

    /** A root the job created (a timer start event) is anchored by its process definition key, not its new id. */
    @Test
    void row6TheRootTheJobCreatedIsAnchoredByItsDefinitionKey() {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey("key-timer")
                .singleResult();
        assertThat(run(job))
                .containsExactly(
                        "operaton:" + job.getId() + ":+key-timer:key-timer/send:1",
                        "operaton:" + job.getId() + ":+key-timer:key-timer/sendAgain:1");
    }

    @Test
    void row5SignalThrowContinuesThreePreExistingInstances() {
        List<String> waiters = List.of(startWaiter(), startWaiter(), startWaiter());
        Job job = asyncJobOf("key-thrower");

        List<String> first = failingRun(job);
        Map<String, String> firstByInstance = KeyProbe.drainByInstance();
        assertThat(first).as("keys of the failed run").hasSize(3);
        assertThat(new HashSet<>(first)).as("(i) pairwise distinct: %s", first).hasSameSizeAs(first);

        String fourth = startWaiter();
        List<String> second = retry(job);
        Map<String, String> secondByInstance = KeyProbe.drainByInstance();

        assertThat(second).as("the retry reaches the fourth receiver too").hasSize(4);
        assertThat(new HashSet<>(second))
                .as("(i) pairwise distinct: %s", second)
                .hasSameSizeAs(second);
        for (String waiter : waiters) {
            assertThat(secondByInstance.get(waiter))
                    .as("(iii) the key of receiver %s after a fourth started waiting", waiter)
                    .isEqualTo(firstByInstance.get(waiter));
        }
        assertThat(secondByInstance.get(fourth)).isNotIn(firstByInstance.values());
    }

    @Test
    void row5WithoutAChangeTheRetryDerivesTheSameKeys() {
        startWaiter();
        startWaiter();
        startWaiter();
        distinctAndRepeatable(asyncJobOf("key-thrower"), 3);
    }

    @Test
    void row6TimerStartEventWhoseInstanceSendsTwice() {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey("key-timer")
                .singleResult();
        distinctAndRepeatable(job, 2);
    }

    // ------------------------------------------------------------------------------------------------ steps

    private Job asyncJobOf(String processKey) {
        String instance =
                engine.getRuntimeService().startProcessInstanceByKey(processKey).getId();
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance)
                .singleResult();
    }

    private String startWaiter() {
        return engine.getRuntimeService()
                .startProcessInstanceByKey("key-waiter")
                .getId();
    }

    private void distinctAndRepeatable(Job job, int expectedKeys) {
        List<String> first = failingRun(job);
        assertThat(first).as("keys of the failed run").hasSize(expectedKeys);
        assertThat(new HashSet<>(first)).as("(i) pairwise distinct: %s", first).hasSameSizeAs(first);
        List<String> second = retry(job);
        assertThat(second).as("(ii) the retry derives the same keys").isEqualTo(first);
    }

    /** Runs the job to its planned failure and returns the keys of that run. */
    private List<String> failingRun(Job job) {
        KeyProbe.failRuns(true);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("planned failure of the run");
        return KeyProbe.drain();
    }

    /** Runs the same job again, to the end, and returns the keys of that run. */
    private List<String> retry(Job job) {
        KeyProbe.failRuns(false);
        engine.getManagementService().executeJob(job.getId());
        return KeyProbe.drain();
    }

    private List<String> run(Job job) {
        return retry(job);
    }

    // ------------------------------------------------------------------------------------------------ fixtures

    /** Row 1: a parallel multi-instance task, 3 items. */
    private static BpmnModelInstance miTask() {
        return Bpmn.createExecutableProcess("key-mi-task")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("send")
                .operatonAsyncBefore()
                .operatonClass(RECORD)
                .multiInstance()
                .parallel()
                .cardinality("3")
                .multiInstanceDone()
                .serviceTask("fail")
                .operatonClass(FAIL)
                .endEvent()
                .done();
    }

    /** Row 2: a loop back via a gateway, 3 passes, all in the job of the first task (the loop target is not async). */
    private static BpmnModelInstance loop() {
        return Bpmn.createExecutableProcess("key-loop")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("begin")
                .operatonAsyncBefore()
                .operatonExpression("${true}")
                .serviceTask("bump")
                .operatonClass(KeyProbe.Bump.class.getName())
                .serviceTask("send")
                .operatonClass(RECORD)
                .exclusiveGateway("again")
                .condition("more", "${n < 3}")
                .connectTo("bump")
                .moveToNode("again")
                .condition("done", "${n >= 3}")
                .serviceTask("fail")
                .operatonClass(FAIL)
                .endEvent()
                .done();
    }

    /** Called by row 3: one non-async sending task. */
    private static BpmnModelInstance childSend() {
        return Bpmn.createExecutableProcess("key-child-send")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("send")
                .operatonClass(RECORD)
                .endEvent()
                .done();
    }

    /** Row 3: a parallel multi-instance call activity, 3 children that send once each. */
    private static BpmnModelInstance miCall() {
        return Bpmn.createExecutableProcess("key-mi-call")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .callActivity("call")
                .operatonAsyncBefore()
                .calledElement("key-child-send")
                .multiInstance()
                .parallel()
                .cardinality("3")
                .multiInstanceDone()
                .serviceTask("fail")
                .operatonClass(FAIL)
                .endEvent()
                .done();
    }

    /** Called by row 4: a parallel multi-instance sending task, 3 items. */
    private static BpmnModelInstance childMi() {
        return Bpmn.createExecutableProcess("key-child-mi")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("send")
                .operatonClass(RECORD)
                .multiInstance()
                .parallel()
                .cardinality("3")
                .multiInstanceDone()
                .endEvent()
                .done();
    }

    /** Row 4: the process with the multi-instance task, called twice (a parallel multi-instance call activity). */
    private static BpmnModelInstance callTwice() {
        return Bpmn.createExecutableProcess("key-call-twice")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .callActivity("call")
                .operatonAsyncBefore()
                .calledElement("key-child-mi")
                .multiInstance()
                .parallel()
                .cardinality("2")
                .multiInstanceDone()
                .serviceTask("fail")
                .operatonClass(FAIL)
                .endEvent()
                .done();
    }

    /** Row 5, the receivers: wait for the signal, then send. */
    private static BpmnModelInstance waiter() {
        return Bpmn.createExecutableProcess("key-waiter")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .intermediateCatchEvent("wait")
                .signal("key-go")
                .serviceTask("send")
                .operatonClass(RECORD)
                .endEvent()
                .done();
    }

    /** Row 5, the job: throw the signal, then fail. */
    private static BpmnModelInstance thrower() {
        return Bpmn.createExecutableProcess("key-thrower")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .intermediateThrowEvent("throw")
                .operatonAsyncBefore()
                .signal("key-go")
                .serviceTask("fail")
                .operatonClass(FAIL)
                .endEvent()
                .done();
    }

    /** Row 6: a timer start event whose instance sends twice. */
    private static BpmnModelInstance timerStart() {
        return Bpmn.createExecutableProcess("key-timer")
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .timerWithDate("2099-01-01T00:00:00")
                .serviceTask("send")
                .operatonClass(RECORD)
                .serviceTask("sendAgain")
                .operatonClass(RECORD)
                .serviceTask("fail")
                .operatonClass(FAIL)
                .endEvent()
                .done();
    }
}
