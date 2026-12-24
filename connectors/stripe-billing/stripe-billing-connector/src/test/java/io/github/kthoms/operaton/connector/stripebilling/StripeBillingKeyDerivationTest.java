/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The class-level check of the derived idempotency key, in a real embedded engine: every shape of repeated call
 * inside one job (multi-instance, loop, call activities, a signal that continues several instances, a timer start)
 * yields pairwise distinct keys, and a failed job run again yields the same keys.
 */
class StripeBillingKeyDerivationTest {

    // referencing the stubs starts them, and publishes their ports, before the engine below is built
    private static final Object STUBS = StripeStubs.WIREMOCK;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deploy() {
        KeyProbe.reset(false);
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("stripe-billing-key-derivation")
                .addClasspathResource("bpmn/key-mi-task.bpmn")
                .addClasspathResource("bpmn/key-loop.bpmn")
                .addClasspathResource("bpmn/key-child-send.bpmn")
                .addClasspathResource("bpmn/key-mi-call.bpmn")
                .addClasspathResource("bpmn/key-child-mi.bpmn")
                .addClasspathResource("bpmn/key-call-twice.bpmn")
                .addClasspathResource("bpmn/key-signal-waiter.bpmn")
                .addClasspathResource("bpmn/key-signal-thrower.bpmn")
                .addClasspathResource("bpmn/key-timer.bpmn")
                .addClasspathResource("bpmn/key-cyrillic.bpmn")
                .addClasspathResource("bpmn/key-latin1.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    @AfterEach
    void cleanUp() {
        KeyProbe.reset(false);
    }

    private static Job jobOf(String processKey) {
        return engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey(processKey)
                .singleResult();
    }

    private static Job asyncJobOf(String processKey) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(engine.getRuntimeService()
                        .startProcessInstanceByKey(processKey)
                        .getId())
                .singleResult();
    }

    /** Runs the job to its planned failure and returns the keys of that run. */
    private static List<String> failingRun(Job job) {
        KeyProbe.failRuns(true);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("planned failure of the run");
        return KeyProbe.drain();
    }

    /** Runs the same job again, to the end, and returns the keys of that run. */
    private static List<String> retry(Job job) {
        KeyProbe.failRuns(false);
        engine.getManagementService().executeJob(job.getId());
        return KeyProbe.drain();
    }

    private static void assertDistinctAndRepeatable(Supplier<Job> jobSupplier, int expectedKeys) {
        Job job = jobSupplier.get();
        List<String> first = failingRun(job);
        assertThat(first).as("keys of the failed run").hasSize(expectedKeys);
        assertThat(new HashSet<>(first)).as("(i) pairwise distinct: %s", first).hasSameSizeAs(first);
        List<String> second = retry(job);
        assertThat(second).as("(ii) the retry derives the same keys").isEqualTo(first);
    }

    @Test
    void row1ParallelMultiInstanceTask() {
        assertDistinctAndRepeatable(() -> asyncJobOf("key-mi-task"), 3);
    }

    @Test
    void row2LoopBackViaAGateway() {
        assertDistinctAndRepeatable(() -> asyncJobOf("key-loop"), 3);
    }

    @Test
    void row3ParallelMultiInstanceCallActivity() {
        assertDistinctAndRepeatable(() -> asyncJobOf("key-mi-call"), 3);
    }

    @Test
    void row4CalledProcessWithMultiInstanceTaskCalledTwice() {
        assertDistinctAndRepeatable(() -> asyncJobOf("key-call-twice"), 6);
    }

    @Test
    void row5SignalThrowContinuesThreeInstances() {
        for (int i = 0; i < 3; i++) {
            engine.getRuntimeService().startProcessInstanceByKey("key-signal-waiter");
        }
        assertDistinctAndRepeatable(() -> asyncJobOf("key-signal-thrower"), 3);
    }

    @Test
    void row5aFourthWaitingInstanceStartedBetweenTheRunsLeavesTheKeysOfTheOthers() {
        for (int i = 0; i < 3; i++) {
            engine.getRuntimeService().startProcessInstanceByKey("key-signal-waiter");
        }
        Job job = asyncJobOf("key-signal-thrower");
        List<String> first = failingRun(job);
        Map<String, String> firstByInstance = KeyProbe.drainByInstance();
        assertThat(first).hasSize(3);
        assertThat(new HashSet<>(first)).hasSameSizeAs(first);

        engine.getRuntimeService().startProcessInstanceByKey("key-signal-waiter");
        List<String> second = retry(job);
        Map<String, String> secondByInstance = KeyProbe.drainByInstance();

        assertThat(secondByInstance)
                .as("(iii) each of the original three instances gets the key it got before")
                .containsAllEntriesOf(firstByInstance);
        assertThat(second).hasSize(4);
        assertThat(new HashSet<>(second)).hasSameSizeAs(second);
    }

    @Test
    void row6TimerStartInstanceSendsTwice() {
        assertDistinctAndRepeatable(() -> jobOf("key-timer"), 2);
    }

    @Test
    void thePlainCaseIsInstanceJobActivityPass() {
        Job job = asyncJobOf("key-mi-task");
        List<String> keys = failingRun(job);
        String instance = job.getProcessInstanceId();
        // multi-instance is not the plain case; the loop's first pass is: operaton-<instance>-<job>-<activity>-<n>
        assertThat(keys).allSatisfy(key -> assertThat(key).contains(instance).contains(job.getId()));
        KeyProbe.reset(false);

        Job loopJob = asyncJobOf("key-loop");
        List<String> loopKeys = failingRun(loopJob);
        assertThat(loopKeys)
                .containsExactly(
                        "operaton-" + loopJob.getProcessInstanceId() + "-" + loopJob.getId() + "-send-1",
                        "operaton-" + loopJob.getProcessInstanceId() + "-" + loopJob.getId() + "-send-2",
                        "operaton-" + loopJob.getProcessInstanceId() + "-" + loopJob.getId() + "-send-3");
    }

    @ParameterizedTest
    @ValueSource(strings = {"key-cyrillic", "key-latin1"})
    void anActivityIdOutsidePrintableAsciiGivesAHashedKeyThatRepeatsOnARetry(String processKey) {
        Job job = asyncJobOf(processKey);
        List<String> first = failingRun(job);
        assertThat(first).singleElement().satisfies(key -> assertThat(key).matches("operaton-sha256-[0-9a-f]{64}"));
        assertThat(retry(job)).as("the retry derives the same key").isEqualTo(first);
    }
}
