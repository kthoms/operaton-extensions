/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * close() must not return before the interrupted running send has reported its own failure: the running task here
 * takes 200 ms to report after the interrupt, so a close() that returns right after {@code shutdownNow()} reads the
 * count too early, every time.
 */
class AfterCommitDispatcherCloseTest {

    private static final class Counting implements AfterCommitDispatcher.Task {
        final AtomicInteger reported;

        Counting(AtomicInteger reported) {
            this.reported = reported;
        }

        @Override
        public String description() {
            return "queued task";
        }

        @Override
        public void run() {
            throw new AssertionError("the queued task must be abandoned, never run");
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            reported.incrementAndGet();
        }
    }

    private static final class Stalled implements AfterCommitDispatcher.Task {
        final CountDownLatch entered = new CountDownLatch(1);
        final AtomicInteger reported;

        Stalled(AtomicInteger reported) {
            this.reported = reported;
        }

        @Override
        public String description() {
            return "stalled task";
        }

        @Override
        public void run() {
            entered.countDown();
            try {
                new CountDownLatch(1).await(); // the stalled broker; only the interrupt ends it
            } catch (InterruptedException e) {
                // the report after the interrupt is slower than the caller of close(): 200 ms of cleanup
                long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200);
                while (System.nanoTime() < end) {
                    Thread.onSpinWait();
                }
                reported.incrementAndGet();
            }
        }

        @Override
        public void onAbandoned(RuntimeException reason) {
            throw new AssertionError("a running task is interrupted, not abandoned");
        }
    }

    @Test
    void closeReturnsOnlyAfterTheInterruptedRunningTaskReportedAndTheQueuedOneIsReported() throws Exception {
        AtomicInteger reported = new AtomicInteger();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(500));
        Stalled stalled = new Stalled(reported);
        dispatcher.submit(stalled);
        assertThat(stalled.entered.await(10, TimeUnit.SECONDS)).isTrue();
        dispatcher.submit(new Counting(reported));

        dispatcher.close();

        assertThat(reported).hasValue(2);
    }
}
