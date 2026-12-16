/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.healthprobes.internal.BoundedRunner;
import io.github.kthoms.operaton.plugin.healthprobes.internal.Check;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Probes of a group share nothing but an evaluation that overlaps them in time: back-to-back probes across the closing of
 * a gate (regression: a stray evaluation of an earlier probe was joined and reported UP), overlapping probes from two
 * threads, and a stalled evaluation of an earlier probe.
 */
class HealthChecksProbeTest {

    private static final List<String> GROUP = List.of("first", "second");

    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "health-checks-probe-test");
        thread.setDaemon(true);
        return thread;
    });
    private final CompletableFuture<List<CheckResult>> b = new CompletableFuture<>();
    private volatile CountDownLatch gate = new CountDownLatch(0);

    @AfterEach
    void tearDown() {
        gate.countDown();
        executor.shutdownNow();
    }

    private final class Gated implements Check {
        private final String name;
        final AtomicInteger evaluations = new AtomicInteger();

        Gated(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Outcome evaluate() throws InterruptedException {
            evaluations.incrementAndGet();
            gate.await();
            return Outcome.up("answered");
        }
    }

    private HealthChecks checks(Gated first, Gated second, long timeoutMillis) {
        return new HealthChecks(
                List.of(
                        new BoundedRunner(first, timeoutMillis, 0, executor),
                        new BoundedRunner(second, timeoutMillis, 0, executor)),
                () -> false,
                () -> {});
    }

    @Test
    void backToBackProbesAcrossAGateCloseAreDownWithoutCacheTtlOrStrayEvaluations() {
        Gated first = new Gated("first");
        Gated second = new Gated("second");
        HealthChecks checks = checks(first, second, 300);

        List<CheckResult> up = checks.check(GROUP);
        gate = new CountDownLatch(1);
        List<CheckResult> down = checks.check(GROUP);

        assertThat(up).extracting(CheckResult::status).containsOnly(HealthStatus.UP);
        assertThat(down).extracting(CheckResult::status).containsOnly(HealthStatus.DOWN);
        assertThat(down).extracting(CheckResult::detail).containsOnly("timed out after 300 ms");
        await().atMost(Duration.ofSeconds(10))
                .until(() -> first.evaluations.get() == 2 && second.evaluations.get() == 2);
    }

    @Test
    void probeFromTwoThreadsOverlappingInTimeShareTheEvaluationAndBothAreUpWhenItSucceeds() throws Exception {
        gate = new CountDownLatch(1);
        Gated first = new Gated("first");
        Gated second = new Gated("second");
        HealthChecks checks = new HealthChecks(
                List.of(new BoundedRunner(first, 10_000, 0, executor), new BoundedRunner(second, 10_000, 0, executor)),
                () -> false,
                () -> {});

        CompletableFuture<List<CheckResult>> a = CompletableFuture.supplyAsync(() -> checks.check(GROUP), executor);
        await().atMost(Duration.ofSeconds(10))
                .until(() -> first.evaluations.get() == 1 && second.evaluations.get() == 1);
        Thread threadB = new Thread(() -> b.complete(checks.check(GROUP)), "probe-b");
        threadB.setDaemon(true);
        threadB.start();
        // B has joined both running evaluations once it waits for the first one
        await().atMost(Duration.ofSeconds(10)).until(() -> threadB.getState() == Thread.State.TIMED_WAITING);
        gate.countDown();

        assertThat(a.join()).extracting(CheckResult::status).containsOnly(HealthStatus.UP);
        assertThat(b.join()).extracting(CheckResult::status).containsOnly(HealthStatus.UP);
        assertThat(first.evaluations).hasValue(1);
        assertThat(second.evaluations).hasValue(1);
    }

    @Test
    void aProbeAfterATimedOutProbeIsDownStillRunningNotUpAndStartsNoSecondEvaluation() {
        gate = new CountDownLatch(1);
        Gated first = new Gated("first");
        Gated second = new Gated("second");
        HealthChecks checks = checks(first, second, 200);
        assertThat(checks.check(GROUP)).extracting(CheckResult::detail).containsOnly("timed out after 200 ms");

        List<CheckResult> next = checks.check(GROUP);

        assertThat(next).extracting(CheckResult::status).containsOnly(HealthStatus.DOWN);
        assertThat(next)
                .extracting(CheckResult::detail)
                .allSatisfy(d -> assertThat(d).startsWith("still running"));
        await().atMost(Duration.ofSeconds(10)).until(() -> first.evaluations.get() == 1);
        assertThat(first.evaluations).hasValue(1);

        gate.countDown();
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(checks.check(GROUP))
                        .extracting(CheckResult::status)
                        .containsOnly(HealthStatus.UP));
    }
}
