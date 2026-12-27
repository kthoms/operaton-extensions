/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.a2a.KeyProbe.Call;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The class-level check of the default messageId derived in a job, in a real embedded engine.
 *
 * <ul>
 *   <li>Every shape of repeated send inside one job (multi-instance, loop, call activities, a process a delegate
 *       starts, a signal that continues several instances, a timer start) yields (i) pairwise distinct ids, where
 *       0.2.0 gave every send of one activity in the job the same id and an agent dropped all but the first, and (ii)
 *       the same ids when the failed job runs again.
 *   <li>The first send of an activity in the plain case (the job's own process instance, a parent of it or an
 *       instance the job created) keeps the id of version 0.2.0, computed here by {@link #v020Id} (a copy of the 0.2.0
 *       code), so a job that failed before an upgrade retries with the same id.
 *   <li>(iii) A receiver of a signal keeps its id when another receiver is delivered before it in the retry.
 * </ul>
 */
class A2aKeyDerivationTest {

    // not final: ProcessEngineExtension injects the engine into a field of that type
    static ProcessEngine ENGINE = TestEngines.build("a2a-key-derivation", new A2aPlugin());

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().useProcessEngine(ENGINE).build();

    @AfterAll
    static void stop() {
        ENGINE.close();
    }

    @BeforeEach
    void deploy() {
        KeyProbe.reset(false);
        Deployment deployment = ENGINE.getRepositoryService()
                .createDeployment()
                .name("a2a-key-derivation")
                .addClasspathResource("bpmn/key-derive-mi-task.bpmn")
                .addClasspathResource("bpmn/key-derive-loop.bpmn")
                .addClasspathResource("bpmn/key-derive-child-send.bpmn")
                .addClasspathResource("bpmn/key-derive-mi-call.bpmn")
                .addClasspathResource("bpmn/key-derive-child-mi.bpmn")
                .addClasspathResource("bpmn/key-derive-call-twice.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-waiter.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-thrower.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-mixed.bpmn")
                .addClasspathResource("bpmn/key-derive-timer.bpmn")
                .addClasspathResource("bpmn/key-derive-mi-seq.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-twins.bpmn")
                .addClasspathResource("bpmn/key-derive-nonascii.bpmn")
                .addClasspathResource("bpmn/key-derive-parent-of-async.bpmn")
                .addClasspathResource("bpmn/key-derive-child-async.bpmn")
                .addClasspathResource("bpmn/key-derive-start-root.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    @AfterEach
    void cleanUp() {
        KeyProbe.reset(false);
    }

    private static String id(String text) {
        return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * The messageId version 0.2.0 sent from a job: a copy of the job branch of {@code A2aOperation.messageId} at the
     * tag {@code connectors/a2a/v0.2.0} ({@code git show connectors/a2a/v0.2.0:connectors/a2a/a2a-connector/src/main/
     * java/io/github/kthoms/operaton/connector/a2a/A2aOperation.java}, lines 385-393), with the job id and the current
     * activity id as parameters. It has no counter: every send of the activity in the run got this id.
     */
    private static String v020Id(String jobId, String currentActivityId) {
        String key = "job:" + jobId + ":" + currentActivityId;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    /**
     * The ids of the sends of one run in the plain case: the first send of an activity keeps 0.2.0's id, the
     * {@code n}-th one (counted over every send of the activity in the run) is named {@code
     * job:<job>:<process instance of the job>:<activity>:<n>}.
     */
    private static List<String> plainIds(Job job, List<Call> calls) {
        Map<String, Integer> passes = new HashMap<>();
        String instance = job.getProcessInstanceId() == null ? "" : job.getProcessInstanceId();
        List<String> ids = new ArrayList<>();
        for (Call call : calls) {
            int pass = passes.merge(call.activityId(), 1, Integer::sum);
            ids.add(
                    pass == 1
                            ? v020Id(job.getId(), call.activityId())
                            : id("job:" + job.getId() + ":" + instance + ":" + call.activityId() + ":" + pass));
        }
        return ids;
    }

    /** The one job of a process definition (a timer start event's, or the job of a called child). */
    private static Job jobOfDefinition(String processKey) {
        return ENGINE.getManagementService()
                .createJobQuery()
                .processDefinitionKey(processKey)
                .singleResult();
    }

    private static Job asyncJobOf(String processKey) {
        return ENGINE.getManagementService()
                .createJobQuery()
                .processInstanceId(ENGINE.getRuntimeService()
                        .startProcessInstanceByKey(processKey)
                        .getId())
                .singleResult();
    }

    /** Runs the job to its planned failure and returns the sends of that run. */
    private static List<Call> failingRun(Job job) {
        KeyProbe.failRuns(true);
        assertThatThrownBy(() -> ENGINE.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("planned failure of the run");
        return KeyProbe.drain();
    }

    /** Runs the same job again, to the end, and returns the sends of that run. */
    private static List<Call> retry(Job job) {
        KeyProbe.failRuns(false);
        ENGINE.getManagementService().executeJob(job.getId());
        return KeyProbe.drain();
    }

    private static List<String> ids(List<Call> calls) {
        return calls.stream().map(Call::id).toList();
    }

    /** Asserts (i) and (ii) and returns the sends of the first run. */
    private static List<Call> assertDistinctAndRepeatable(Job job, int expectedSends) {
        List<Call> first = failingRun(job);
        assertThat(first).as("sends of the failed run").hasSize(expectedSends);
        assertThat(new HashSet<>(ids(first)))
                .as("(i) pairwise distinct: %s", ids(first))
                .hasSameSizeAs(first);
        List<Call> second = retry(job);
        assertThat(ids(second)).as("(ii) the retry derives the same ids").isEqualTo(ids(first));
        return first;
    }

    private static Map<String, String> idByInstance(List<Call> calls) {
        Map<String, String> byInstance = new HashMap<>();
        calls.forEach(c -> byInstance.put(c.instanceId(), c.id()));
        return byInstance;
    }

    private static List<String> startWaiters(int count) {
        List<String> waiters = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            waiters.add(ENGINE.getRuntimeService()
                    .startProcessInstanceByKey("key-derive-signal-waiter")
                    .getId());
        }
        return waiters;
    }

    // ---------------------------------------------------------------- the plain case

    /**
     * Rows 1 (parallel multi-instance task), 1b (sequential), 2 (loop), 3 (multi-instance call activity), 4 (a called
     * process with a multi-instance task, called twice), a root process a delegate starts in the job, and a non-ASCII
     * activity id: (i) distinct, which 0.2.0 was not for any row with more than one send, (ii) repeated, and the first
     * send of each activity with 0.2.0's id.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "key-derive-mi-task,3",
        "key-derive-mi-seq,3",
        "key-derive-loop,3",
        "key-derive-mi-call,3",
        "key-derive-call-twice,6",
        "key-derive-start-root,2",
        "key-derive-nonascii,1"
    })
    void aPlainSendKeepsTheIdOfVersion020ForTheFirstSendOfAnActivity(String process, int sends) {
        Job job = asyncJobOf(process);
        List<Call> first = assertDistinctAndRepeatable(job, sends);
        assertThat(first.get(0).id())
                .as("0.2.0's id")
                .isEqualTo(v020Id(job.getId(), first.get(0).activityId()));
        assertThat(ids(first)).isEqualTo(plainIds(job, first));
    }

    @Test
    void row2LoopBackViaAGatewayIdsSpelledOut() {
        Job job = asyncJobOf("key-derive-loop");
        List<Call> first = assertDistinctAndRepeatable(job, 3);
        String p = "job:" + job.getId() + ":" + job.getProcessInstanceId() + ":";
        assertThat(ids(first)).containsExactly(id("job:" + job.getId() + ":send"), id(p + "send:2"), id(p + "send:3"));
    }

    @Test
    void row6TimerStartInstanceSendsTwice() {
        Job job = jobOfDefinition("key-derive-timer");
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        assertThat(ids(first))
                .isEqualTo(plainIds(job, first))
                .containsExactly(id("job:" + job.getId() + ":send"), id("job:" + job.getId() + "::send:2"));
    }

    /**
     * The job of an asynchronous task inside a called (child) process instance that existed before the job: the send
     * in the child and the send in the parent after the child ended both keep 0.2.0's id.
     */
    @Test
    void aTaskInACalledChildThatExistedBeforeTheJobKeepsTheIdOfVersion020() {
        String parent = ENGINE.getRuntimeService()
                .startProcessInstanceByKey("key-derive-parent-of-async")
                .getId();
        Job job = jobOfDefinition("key-derive-child-async");
        assertThat(job.getProcessInstanceId()).as("the job is the child's").isNotEqualTo(parent);
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        assertThat(first).extracting(Call::instanceId).containsExactly(job.getProcessInstanceId(), parent);
        assertThat(ids(first)).containsExactly(v020Id(job.getId(), "send"), v020Id(job.getId(), "after"));
    }

    // ---------------------------------------------------------------- receivers of a signal: anchored

    @Test
    void row5SignalThrowContinuesThreeInstances() {
        List<String> waiters = startWaiters(3);
        Job job = asyncJobOf("key-derive-signal-thrower");
        List<Call> first = assertDistinctAndRepeatable(job, 3);
        // each receiver is anchored at its own (pre-existing) instance, not counted in the thrower's
        assertThat(idByInstance(first)).hasSize(3).allSatisfy((instance, id) -> {
            assertThat(waiters).contains(instance);
            assertThat(id).isEqualTo(id("job:" + job.getId() + ":" + instance + ":key-derive-signal-waiter/send:1"));
        });
    }

    /**
     * (iii) Further waiting instances are started one at a time, the failed job running again after each, until one
     * of them is delivered before one of the original three (the delivery order follows the hash of the subscription
     * ids). The original instances keep their ids throughout.
     */
    @Test
    void row5AReceiverDeliveredBeforeTheOriginalsLeavesTheirIds() {
        List<String> originals = startWaiters(3);
        Job job = asyncJobOf("key-derive-signal-thrower");
        Map<String, String> firstByInstance = idByInstance(failingRun(job));
        assertThat(firstByInstance).containsOnlyKeys(originals);

        boolean overtaken = false;
        for (int attempt = 0; attempt < 40 && !overtaken; attempt++) {
            startWaiters(1);
            ENGINE.getManagementService().setJobRetries(job.getId(), 3);
            List<Call> run = failingRun(job);
            assertThat(new HashSet<>(ids(run))).as("(i)").hasSameSizeAs(run);
            List<String> order = run.stream().map(Call::instanceId).toList();
            int lastOriginal = originals.stream().mapToInt(order::indexOf).max().orElseThrow();
            overtaken = order.subList(0, lastOriginal).stream().anyMatch(i -> !originals.contains(i));
            assertThat(idByInstance(run))
                    .as("(iii) the original instances keep their ids (delivery order %s)", order)
                    .containsAllEntriesOf(firstByInstance);
        }
        assertThat(overtaken)
                .as("a later waiting instance was delivered before an original one")
                .isTrue();
    }

    /**
     * A signal continues three waiting instances, and the thrower sends with the same activity id: the receivers'
     * sends are anchored at their instances, the thrower's is plain and numbered by every send of the activity before
     * it (0.2.0 gave all four the same id, so an agent started one task for them).
     */
    @Test
    void aPlainSendAfterReceiversOfTheSameActivityIsNumberedAfterThem() {
        startWaiters(3);
        Job job = asyncJobOf("key-derive-signal-mixed");
        List<Call> first = assertDistinctAndRepeatable(job, 4);
        List<String> instances = first.stream().map(Call::instanceId).toList();
        int own = instances.indexOf(job.getProcessInstanceId());
        assertThat(instances.lastIndexOf(job.getProcessInstanceId()))
                .as("one send of the thrower")
                .isEqualTo(own);
        assertThat(first.get(own).id()).isEqualTo(plainIds(job, first).get(own));
    }

    /**
     * Two tokens of one waiting instance at the same catch event have the same path; one signal thrown in a job
     * continues both. They are told apart by the pass, in the order the engine delivers to them, which holds while
     * the set of waiting subscriptions is unchanged (asserted here: (i) and (ii)). No id tells the tokens apart across
     * runs (the engine ends their waiting executions on delivery and continues the last one on the instance itself),
     * so a change of that set between the runs can swap them: the documented limit (3) of the derived id.
     */
    @Test
    void row7SignalContinuesTwoTokensOfOneInstance() {
        String waiter = ENGINE.getRuntimeService()
                .startProcessInstanceByKey("key-derive-signal-twins")
                .getId();
        assertThat(ENGINE.getRuntimeService()
                        .createExecutionQuery()
                        .processInstanceId(waiter)
                        .activityId("wait")
                        .count())
                .as("two tokens wait at the same catch event")
                .isEqualTo(2);
        Job job = asyncJobOf("key-derive-signal-thrower");
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        String p = "job:" + job.getId() + ":" + waiter + ":key-derive-signal-twins/send:";
        assertThat(ids(first)).containsExactlyInAnyOrder(id(p + "1"), id(p + "2"));
    }

    /** Two instances of one process, each with its own job: their ids never meet (the job id differs). */
    @Test
    void twoProcessInstancesDoNotShareIds() {
        Job a = asyncJobOf("key-derive-loop");
        Job b = asyncJobOf("key-derive-loop");
        List<String> idsA = ids(assertDistinctAndRepeatable(a, 3));
        List<String> idsB = ids(assertDistinctAndRepeatable(b, 3));
        assertThat(idsA).doesNotContainAnyElementsOf(idsB);
    }
}
