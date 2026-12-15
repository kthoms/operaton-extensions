/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt.publisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** The bounded sender threads of after-commit sends. */
class AfterCommitDispatcherTest {

    @Test
    void aFullQueueRejectsAtOnceAndNothingIsBufferedWithoutLimit() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch running = new CountDownLatch(1);
        try (AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 2, Duration.ofSeconds(5))) {
            submit(dispatcher, () -> {
                running.countDown();
                await(release);
            });
            running.await();
            submit(dispatcher, () -> {});
            submit(dispatcher, () -> {});
            assertThat(dispatcher.queued()).isEqualTo(2);

            assertThatThrownBy(() -> submit(dispatcher, () -> {})).isInstanceOf(RejectedExecutionException.class);
            release.countDown();
        }
    }

    @Test
    void closeDrainsPendingSendsWithinTheBoundAndThenRejects() throws Exception {
        AtomicInteger done = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 1000, Duration.ofSeconds(5));
        for (int i = 0; i < 3; i++) {
            submit(dispatcher, () -> {
                await(release);
                done.incrementAndGet();
            });
        }

        Thread closer = new Thread(dispatcher::close, "test-closer");
        closer.start();
        // the dispatcher refuses new work as soon as the close is under way; the queued sends are still pending
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> {
            try {
                submit(dispatcher, () -> {});
                return false;
            } catch (RejectedExecutionException e) {
                return true;
            }
        });
        assertThat(done).hasValue(0);
        release.countDown();
        closer.join(10_000);

        assertThat(closer.isAlive()).isFalse();
        assertThat(done).hasValue(3);
        assertThatThrownBy(() -> submit(dispatcher, () -> {})).isInstanceOf(RejectedExecutionException.class);
        dispatcher.close(); // idempotent
    }

    @Test
    void closeAbandonsWhatDoesNotFinishWithinTheBound() {
        CountDownLatch never = new CountDownLatch(1);
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(200));
        submit(dispatcher, () -> await(never));
        submit(dispatcher, () -> {});

        long start = System.nanoTime();
        dispatcher.close();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void closeReportsEachAbandonedEventByDescription() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        List<String> reported = new CopyOnWriteArrayList<>();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(200));
        submit(dispatcher, () -> {
            running.countDown();
            await(never);
        });
        running.await();
        for (String id : List.of("evt-1", "evt-2", "evt-3")) {
            dispatcher.submit(new AfterCommitDispatcher.Task() {
                @Override
                public void run() {
                    throw new AssertionError("must not run");
                }

                @Override
                public String description() {
                    return "message for queue 'q-" + id + "'";
                }

                @Override
                public void onAbandoned(RuntimeException reason) {
                    reported.add(description() + " / " + reason.getMessage());
                }
            });
        }

        dispatcher.close();

        assertThat(reported).hasSize(3);
        assertThat(reported).allSatisfy(r -> assertThat(r).contains("engine shut down"));
        assertThat(reported.get(1)).contains("evt-2");
    }

    @Test
    void aFailingReportOfAnAbandonedEventDoesNotStopTheOthers() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger reported = new AtomicInteger();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(100));
        submit(dispatcher, () -> {
            running.countDown();
            await(never);
        });
        running.await();
        for (int i = 0; i < 2; i++) {
            dispatcher.submit(new AfterCommitDispatcher.Task() {
                public void run() {}

                public String description() {
                    return "e";
                }

                public void onAbandoned(RuntimeException reason) {
                    reported.incrementAndGet();
                    throw new IllegalStateException("handler broke");
                }
            });
        }
        dispatcher.close();
        assertThat(reported).hasValue(2);
    }

    @Test
    void closeReturnsOnlyAfterTheInterruptedRunningSendFinishedItsReport() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean reported = new java.util.concurrent.atomic.AtomicBoolean();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(200));
        submit(dispatcher, () -> {
            running.countDown();
            try {
                never.await();
            } catch (InterruptedException e) {
                // the interrupted send reports its failure after a while, as a failing network call does
                long until = System.nanoTime() + Duration.ofMillis(100).toNanos();
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }
                reported.set(true);
            }
        });
        running.await();

        dispatcher.close();

        assertThat(reported)
                .as("close() returned before the interrupted send reported")
                .isTrue();
    }

    @Test
    void anErrorFromTheReportOfAnAbandonedMessageStillReportsTheOthersWaitsAgainAndIsRethrownAfterwards()
            throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean interruptedSendReported =
                new java.util.concurrent.atomic.AtomicBoolean();
        List<String> reported = new CopyOnWriteArrayList<>();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(200));
        submit(dispatcher, () -> {
            running.countDown();
            try {
                never.await();
            } catch (InterruptedException e) {
                long until = System.nanoTime() + Duration.ofMillis(100).toNanos();
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }
                interruptedSendReported.set(true);
            }
        });
        running.await();
        for (String id : List.of("one", "two", "three")) {
            dispatcher.submit(new AfterCommitDispatcher.Task() {
                @Override
                public void run() {
                    throw new AssertionError("must not run");
                }

                @Override
                public String description() {
                    return id;
                }

                @Override
                public void onAbandoned(RuntimeException reason) {
                    reported.add(id);
                    if (id.equals("one")) {
                        throw new InternalError("a fatal error from the handler");
                    }
                    if (id.equals("two")) {
                        throw new AssertionError("an Error from the handler");
                    }
                }
            });
        }

        assertThatThrownBy(dispatcher::close)
                .isInstanceOf(InternalError.class)
                .hasMessage("a fatal error from the handler");

        assertThat(reported).containsExactly("one", "two", "three");
        assertThat(interruptedSendReported).as("the second wait happened").isTrue();
    }

    @Test
    void anOrdinaryErrorFromTheReportOfAnAbandonedMessageIsLoggedAndCloseCompletes() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger reported = new AtomicInteger();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(100));
        submit(dispatcher, () -> {
            running.countDown();
            await(never);
        });
        running.await();
        for (int i = 0; i < 2; i++) {
            dispatcher.submit(new AfterCommitDispatcher.Task() {
                public void run() {}

                public String description() {
                    return "e";
                }

                public void onAbandoned(RuntimeException reason) {
                    reported.incrementAndGet();
                    throw new AssertionError("an Error from the handler");
                }
            });
        }

        dispatcher.close();

        assertThat(reported).hasValue(2);
        assertThat(dispatcher.isClosed()).isTrue();
    }

    @Test
    void theFatalErrorOfTheFirstAbandonSurvivesAnInterruptOfTheSecondWait() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        List<String> reported = new CopyOnWriteArrayList<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> thrown =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Thread> closer =
                new java.util.concurrent.atomic.AtomicReference<>();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(200));
        submit(dispatcher, () -> {
            running.countDown();
            await(never);
        });
        running.await();
        for (String id : List.of("one", "two", "three")) {
            dispatcher.submit(new AfterCommitDispatcher.Task() {
                @Override
                public void run() {
                    throw new AssertionError("must not run");
                }

                @Override
                public String description() {
                    return id;
                }

                @Override
                public void onAbandoned(RuntimeException reason) {
                    reported.add(id);
                    if (id.equals("one")) {
                        throw new InternalError("fatal of the first abandon");
                    }
                    if (id.equals("three")) {
                        // runs on the closing thread: its next wait (the second one) is interrupted at once
                        closer.get().interrupt();
                    }
                }
            });
        }
        Thread thread = new Thread(
                () -> {
                    try {
                        dispatcher.close();
                    } catch (Throwable t) {
                        thrown.set(t);
                    }
                },
                "test-closer");
        closer.set(thread);
        // the first wait times out after 200 ms because the running send never ends
        thread.start();
        thread.join(30_000);

        assertThat(thrown.get()).isInstanceOf(InternalError.class).hasMessage("fatal of the first abandon");
        assertThat(reported).containsExactly("one", "two", "three");
        assertThat(dispatcher.isClosed()).isTrue();
    }

    @Test
    void theSettingsAreValidated() {
        assertThatThrownBy(() -> new AfterCommitDispatcher(0, 1, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("threads");
        assertThatThrownBy(() -> new AfterCommitDispatcher(1, 0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("queue capacity");
        assertThatThrownBy(() -> new AfterCommitDispatcher(1, 1, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdown timeout");
        assertThatThrownBy(() -> new AfterCommitDispatcher(1, 1, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("shutdown timeout");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Wraps a plain action into a task; its report of an abandonment is not needed by these tests. */
    private static void submit(AfterCommitDispatcher dispatcher, Runnable action) {
        dispatcher.submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                action.run();
            }

            @Override
            public String description() {
                return "test task";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {}
        });
    }
}
