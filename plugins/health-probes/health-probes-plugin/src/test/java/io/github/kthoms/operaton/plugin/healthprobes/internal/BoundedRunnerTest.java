/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.healthprobes.CheckResult;
import io.github.kthoms.operaton.plugin.healthprobes.HealthStatus;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The time bound: a check that never answers makes the probe return DOWN within the bound, never hang. */
class BoundedRunnerTest {

    private static final long BOUND_MILLIS = 200;

    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "bounded-runner-test");
        thread.setDaemon(true);
        return thread;
    });
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicInteger started = new AtomicInteger();

    @AfterEach
    void tearDown() {
        release.countDown();
        executor.shutdownNow();
    }

    private Check stalledUntilReleased() {
        return new Check() {
            @Override
            public String name() {
                return "stalled";
            }

            @Override
            public Outcome evaluate() throws InterruptedException {
                started.incrementAndGet();
                release.await();
                return Outcome.up("answered");
            }
        };
    }

    @Test
    void aStalledCheckReportsDownWithinTheBound() {
        BoundedRunner runner = new BoundedRunner(stalledUntilReleased(), BOUND_MILLIS, 0, executor);

        long start = System.nanoTime();
        CheckResult result = runner.run();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).isEqualTo("timed out after 200 ms");
        assertThat(result.name()).isEqualTo("stalled");
        assertThat(elapsed)
                .isGreaterThanOrEqualTo(Duration.ofMillis(BOUND_MILLIS))
                .isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void repeatedProbesOfAStalledCheckStartNoFurtherEvaluation() {
        BoundedRunner runner = new BoundedRunner(stalledUntilReleased(), BOUND_MILLIS, 0, executor);

        for (int i = 0; i < 5; i++) {
            assertThat(runner.run().status()).isEqualTo(HealthStatus.DOWN);
        }

        assertThat(started).hasValue(1);
    }

    @Test
    void theCheckRecoversWhenTheStalledCallReturns() {
        BoundedRunner runner = new BoundedRunner(stalledUntilReleased(), BOUND_MILLIS, 0, executor);
        assertThat(runner.run().status()).isEqualTo(HealthStatus.DOWN);

        release.countDown();

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            CheckResult result = runner.run();
            assertThat(result.status()).isEqualTo(HealthStatus.UP);
            assertThat(result.detail()).isEqualTo("answered");
        });
    }

    @Test
    void anExceptionIsReportedAsDownNamingTheTypeOnly() {
        Check failing = new Check() {
            @Override
            public String name() {
                return "failing";
            }

            @Override
            public Outcome evaluate() {
                throw new IllegalStateException("jdbc:postgresql://db/prod?password=s3cr3t");
            }
        };

        CheckResult result = new BoundedRunner(failing, 5_000, 0, executor).run();

        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).contains("IllegalStateException").doesNotContain("s3cr3t");
    }

    @Test
    void aClosedExecutorReportsDown() {
        executor.shutdownNow();

        CheckResult result = new BoundedRunner(stalledUntilReleased(), BOUND_MILLIS, 0, executor).run();

        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).contains("closed");
        assertThat(started).hasValue(0);
    }

    private static final class Counting implements Check {
        final AtomicInteger evaluations = new AtomicInteger();

        @Override
        public String name() {
            return "counting";
        }

        @Override
        public Outcome evaluate() {
            return Outcome.up("evaluation " + evaluations.incrementAndGet());
        }
    }

    @Test
    void aResultIsServedFromTheCacheUntilTheTtlIsReachedExactly() {
        AtomicLong clock = new AtomicLong();
        Counting counting = new Counting();
        BoundedRunner runner = new BoundedRunner(counting, 5_000, 1_000, executor, clock::get);

        assertThat(runner.run().detail()).isEqualTo("evaluation 1");
        clock.addAndGet(Duration.ofMillis(999).toNanos());
        assertThat(runner.run().detail()).as("age 999 ms < ttl 1000 ms").isEqualTo("evaluation 1");
        clock.addAndGet(Duration.ofMillis(1).toNanos());
        assertThat(runner.run().detail()).as("age 1000 ms = ttl").isEqualTo("evaluation 2");
        assertThat(counting.evaluations).hasValue(2);
    }

    @Test
    void aTtlOfZeroNeverCaches() {
        Counting counting = new Counting();
        BoundedRunner runner = new BoundedRunner(counting, 5_000, 0, executor);

        runner.run();
        runner.run();

        assertThat(counting.evaluations).hasValue(2);
    }

    @Test
    void aTimeOutIsNotCachedAndALateCallerSharesTheDeadlineOfTheRunningEvaluation() {
        AtomicLong clock = new AtomicLong();
        BoundedRunner runner = new BoundedRunner(stalledUntilReleased(), 1_000, 60_000, executor, clock::get);
        BoundedRunner.Pending first = runner.start();
        clock.addAndGet(Duration.ofMillis(1_000).toNanos());

        CheckResult late = runner.start().await();
        CheckResult original = first.await();

        assertThat(late.detail()).isEqualTo("timed out after 1000 ms");
        assertThat(original.detail()).isEqualTo("timed out after 1000 ms");
        assertThat(started).hasValue(1);
    }

    @Test
    void closingTheExecutorWhileACheckBlocksReportsInterruptedAndKeepsTheInterruptFlagOfTheWorker() throws Exception {
        BoundedRunner runner = new BoundedRunner(stalledUntilReleased(), 5_000, 0, executor);
        BoundedRunner.Pending pending = runner.start();
        await().atMost(Duration.ofSeconds(5)).until(() -> started.get() == 1);

        executor.shutdownNow();

        CheckResult result = pending.await();
        assertThat(result.status()).isEqualTo(HealthStatus.DOWN);
        assertThat(result.detail()).contains("interrupted");
    }
}
