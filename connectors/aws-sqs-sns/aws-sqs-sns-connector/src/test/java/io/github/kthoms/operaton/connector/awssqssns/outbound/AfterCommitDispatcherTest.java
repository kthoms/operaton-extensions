/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awssqssns.LogCapture;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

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
    void closeDrainsPendingSendsWithinTheBoundAndThenRejects() {
        AtomicInteger done = new AtomicInteger();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofSeconds(5));
        for (int i = 0; i < 3; i++) {
            submit(dispatcher, () -> {
                sleep(50);
                done.incrementAndGet();
            });
        }

        dispatcher.close();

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
            submit(dispatcher, new AfterCommitDispatcher.Task() {
                @Override
                public void run() {
                    throw new AssertionError("must not run");
                }

                @Override
                public String description() {
                    return "Message " + id + " for the " + "test destination";
                }

                @Override
                public void onAbandoned(RuntimeException reason) {
                    reported.add(description() + " / " + reason.getMessage());
                }
            });
        }

        try (LogCapture log = new LogCapture()) {
            dispatcher.close();
            assertThat(log.text()).contains("evt-1", "evt-2", "evt-3").contains("NOT sent");
        }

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
            submit(dispatcher, new AfterCommitDispatcher.Task() {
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
    void anErrorOfTheFailureHandlerSkipsNeitherTheOtherEventsNorTheSecondWaitAndIsRethrownAfterThem() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean settled = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean runningWasAbandoned = new java.util.concurrent.atomic.AtomicBoolean();
        List<String> reported = new CopyOnWriteArrayList<>();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(500));
        // the running send needs a while after its interrupt: only the second wait lets close() see it settle
        dispatcher.submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                running.countDown();
                try {
                    never.await();
                } catch (InterruptedException e) {
                    sleep(200);
                    settled.set(true);
                }
            }

            @Override
            public String description() {
                return "running";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {
                runningWasAbandoned.set(true);
            }
        });
        running.await();
        List<Throwable> errors =
                List.of(new InternalError("first"), new LinkageError("second"), new IllegalStateException("third"));
        for (int i = 0; i < errors.size(); i++) {
            Throwable failure = errors.get(i);
            String id = "evt-" + i;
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
                    if (failure instanceof Error error) {
                        throw error;
                    }
                    throw (RuntimeException) failure;
                }
            });
        }

        assertThatThrownBy(dispatcher::close).isInstanceOf(InternalError.class).hasMessage("first");

        assertThat(reported).containsExactly("evt-0", "evt-1", "evt-2");
        assertThat(settled).isTrue();
        assertThat(runningWasAbandoned).isFalse();
    }

    @Test
    void anErrorThatIsNotFatalIsLoggedForEveryEventAndCloseReturns() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        AtomicInteger reported = new AtomicInteger();
        AfterCommitDispatcher dispatcher = new AfterCommitDispatcher(1, 10, Duration.ofMillis(100));
        dispatcher.submit(new AfterCommitDispatcher.Task() {
            public void run() {
                running.countDown();
                try {
                    never.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            public String description() {
                return "running";
            }

            public void onAbandoned(RuntimeException reason) {}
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
                    throw new LinkageError("handler broke");
                }
            });
        }

        dispatcher.close();

        assertThat(reported).hasValue(2);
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

    private static void submit(AfterCommitDispatcher dispatcher, Runnable work) {
        if (work instanceof AfterCommitDispatcher.Task task) {
            dispatcher.submit(task);
            return;
        }
        dispatcher.submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                work.run();
            }

            @Override
            public String description() {
                return "test work";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {
                // not reported in these tests
            }
        });
    }

    @Test
    void theDefaultIsOneSenderThreadSoTheSendsKeepTheirOrder() throws Exception {
        assertThat(AfterCommitDispatcher.DEFAULT_THREADS).isEqualTo(1);
        List<Integer> order = new CopyOnWriteArrayList<>();
        try (AfterCommitDispatcher dispatcher = new AfterCommitDispatcher()) {
            for (int i = 0; i < 50; i++) {
                int n = i;
                submit(dispatcher, () -> {
                    if (n % 7 == 0) {
                        sleep(2);
                    }
                    order.add(n);
                });
            }
        }
        assertThat(order)
                .containsExactlyElementsOf(
                        java.util.stream.IntStream.range(0, 50).boxed().toList());
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
