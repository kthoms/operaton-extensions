/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.ordersWorkbook;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

/**
 * The parse bound (parse-timeout, max-concurrent-parses): a read that takes too long fails loudly and is cancelled, N
 * concurrent callers never run more reads than there are slots, and a slot is given back exactly once on every path.
 */
class ParseBoundTest {

    private static final byte[] CSV = utf8("name,qty\nbolt,3\nnut,5\n");

    private static Settings settings(long timeoutMillis, int slots) {
        return new Settings(
                Settings.DEFAULT_MAX_DOCUMENT_BYTES,
                100,
                10,
                100,
                10L * 1024 * 1024,
                100,
                Settings.DEFAULT_MAX_CELLS,
                timeoutMillis,
                slots);
    }

    private static SpreadsheetService service(long timeoutMillis, int slots, Runnable step) {
        return new SpreadsheetService(settings(timeoutMillis, slots), parseThreads(), step);
    }

    private static ExecutorService parseThreads() {
        return Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r, "test-parse");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** A step that blocks until the parse thread is interrupted, then ends the read like an interrupted parser. */
    private static Runnable blockUntilInterrupted(AtomicInteger started, AtomicBoolean interrupted) {
        return () -> {
            started.incrementAndGet();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted.set(true);
                Thread.currentThread().interrupt();
            }
        };
    }

    /** An executor that holds every task until the test runs it: the task of a call does not start by itself. */
    static final class HeldExecutor extends AbstractExecutorService {
        final List<Runnable> held = new ArrayList<>();
        private boolean shutdown;

        @Override
        public synchronized void execute(Runnable command) {
            held.add(command);
        }

        synchronized int heldCount() {
            return held.size();
        }

        synchronized void runHeld() {
            List<Runnable> now = new ArrayList<>(held);
            held.clear();
            now.forEach(Runnable::run);
        }

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return shutdown;
        }
    }

    private static void assertSlotsFree(SpreadsheetService service, int expected) {
        // the slot is released when the parse thread ends, which is just after the caller was told
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(service.availableParseSlots()).isEqualTo(expected));
    }

    // ---- the timeout

    @Test
    void aReadThatRunsPastTheParseTimeoutFailsLoudlyAndIsCancelled() {
        AtomicInteger started = new AtomicInteger();
        AtomicBoolean interrupted = new AtomicBoolean();
        try (SpreadsheetService service = service(200, 2, blockUntilInterrupted(started, interrupted))) {
            long begin = System.nanoTime();
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The read of 'document' took longer than the parse timeout of 200 ms (parse-timeout)");
            assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(10));

            // the parse thread was interrupted (cancelled), and its slot is back
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilTrue(interrupted);
            assertThat(started).hasValue(1);
            assertSlotsFree(service, 2);
        }
    }

    @Test
    void theTimeoutAppliesToXlsxToo() {
        AtomicBoolean interrupted = new AtomicBoolean();
        try (SpreadsheetService service = service(200, 1, blockUntilInterrupted(new AtomicInteger(), interrupted))) {
            assertThatThrownBy(() -> service.read(ordersWorkbook(), SpreadsheetService.ReadRequest.of(Format.XLSX)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessageContaining("took longer than the parse timeout of 200 ms (parse-timeout)");
            assertSlotsFree(service, 1);
        }
    }

    @Test
    void theParseLoopsStopWhenTheThreadIsInterrupted() {
        Settings settings = settings(30_000, 1);
        byte[] xlsx = ordersWorkbook();
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> CsvCodec.read(CSV, java.nio.charset.StandardCharsets.UTF_8, ',', settings))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The read was cancelled (parse-timeout)");
            assertThatThrownBy(() -> XlsxCodec.read(xlsx, null, settings))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The read was cancelled (parse-timeout)");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void aReadWithinTheTimeoutStillSucceedsAndGivesItsSlotBack() {
        try (SpreadsheetService service = service(30_000, 2, () -> {})) {
            assertThat(service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
                            .rows())
                    .hasSize(2);
            assertThat(service.read(ordersWorkbook(), SpreadsheetService.ReadRequest.of(Format.XLSX))
                            .rows())
                    .isNotEmpty();
            assertSlotsFree(service, 2);
        }
    }

    @Test
    void aFailingReadGivesItsSlotBackAndKeepsItsMessage() {
        try (SpreadsheetService service = service(30_000, 1, () -> {})) {
            for (int i = 0; i < 3; i++) {
                assertThatThrownBy(
                                () -> service.read(utf8("a,a\n1,2\n"), SpreadsheetService.ReadRequest.of(Format.CSV)))
                        .isInstanceOf(SpreadsheetOperationException.class)
                        .hasMessageContaining("duplicate header");
            }
            assertSlotsFree(service, 1);
        }
    }

    // ---- the cap on concurrent reads

    @Test
    void manyConcurrentCallersNeverRunMoreReadsThanThereAreSlotsAndAllOfThemFinish() throws Exception {
        int slots = 2;
        int callers = 8;
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        CountDownLatch together = new CountDownLatch(slots);
        Runnable step = () -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                together.countDown();
                // holds the read until the expected number of reads run together, then a short overlap window
                together.await(5, TimeUnit.SECONDS);
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try (SpreadsheetService service = service(30_000, slots, step)) {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
                        .rows()
                        .size()));
            }
            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(2);
            }
            assertThat(together.getCount()).isZero();
            assertThat(maxInFlight).hasValue(slots);
            assertSlotsFree(service, slots);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aReadThatIgnoresTheCancellationKeepsItsSlotSoTheNextCallFailsLoudlyUntilItEnds() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch running = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Runnable step = () -> {
            if (calls.incrementAndGet() == 1) {
                running.countDown();
                // ignores the interrupt of the timeout, like a parser that never reaches a check
                while (release.getCount() > 0) {
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        // ignored on purpose: the test of a read that cannot be stopped
                    }
                }
            }
        };
        try (SpreadsheetService service = service(300, 1, step)) {
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .hasMessageContaining("took longer than the parse timeout of 300 ms (parse-timeout)");
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(service.availableParseSlots()).isZero();

            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("No parse slot became free within the parse timeout of 300 ms: 1 reads are running"
                            + " (max-concurrent-parses)");
            assertThat(service.availableParseSlots()).isZero();

            release.countDown();
            assertSlotsFree(service, 1);
            assertThat(service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
                            .rows())
                    .hasSize(2);
        }
    }

    // ---- the slot comes back when the call gives up before its task started

    @Test
    void aCallThatTimesOutBeforeItsTaskStartedGivesItsSlotBackAndTheTaskNeverRunsLater() {
        HeldExecutor executor = new HeldExecutor();
        AtomicInteger ran = new AtomicInteger();
        try (SpreadsheetService service = new SpreadsheetService(settings(50, 2), executor, ran::incrementAndGet)) {
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The read of 'document' took longer than the parse timeout of 50 ms (parse-timeout)");
            assertThat(executor.heldCount()).isEqualTo(1);
            assertThat(service.availableParseSlots()).isEqualTo(2);

            // the pool thread finally gets to the cancelled task: it must neither read nor release a second time
            executor.runHeld();

            assertThat(service.availableParseSlots()).isEqualTo(2);
            assertThat(ran).hasValue(0);
        }
    }

    @Test
    void everySlotComesBackWhenManyCallsTimeOutBeforeTheirTasksStart() {
        HeldExecutor executor = new HeldExecutor();
        try (SpreadsheetService service = new SpreadsheetService(settings(30, 3), executor, () -> {})) {
            for (int i = 0; i < 10; i++) {
                assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                        .hasMessageContaining("took longer than the parse timeout of 30 ms");
            }
            assertThat(service.availableParseSlots()).isEqualTo(3);
            executor.runHeld();
            assertThat(service.availableParseSlots()).isEqualTo(3);
        }
    }

    @Test
    void aCallThatIsInterruptedBeforeItsTaskStartedGivesItsSlotBack() throws Exception {
        HeldExecutor executor = new HeldExecutor();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicBoolean interruptFlagKept = new AtomicBoolean();
        try (SpreadsheetService service = new SpreadsheetService(settings(30_000, 2), executor, () -> {})) {
            Thread caller = new Thread(() -> {
                try {
                    service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV));
                } catch (Throwable t) {
                    failure.set(t);
                    interruptFlagKept.set(Thread.currentThread().isInterrupted());
                }
            });
            caller.start();
            Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> executor.heldCount() == 1);
            assertThat(service.availableParseSlots()).isEqualTo(1);

            caller.interrupt();
            caller.join(5000);

            assertThat(failure.get())
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The read was interrupted");
            assertThat(interruptFlagKept).isTrue();
            assertThat(service.availableParseSlots()).isEqualTo(2);
            executor.runHeld();
            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    @Test
    void aClosedServiceFailsTheReadAndKeepsItsSlot() {
        SpreadsheetService service = new SpreadsheetService(settings(1000, 2));
        service.close();
        assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The spreadsheet service is closed");
        assertThat(service.availableParseSlots()).isEqualTo(2);
    }

    // ---- the settings

    @Test
    void theDefaultsMatchTheTikaConnector() {
        assertThat(Settings.DEFAULT_PARSE_TIMEOUT_MILLIS).isEqualTo(30_000);
        assertThat(Settings.DEFAULT_MAX_CONCURRENT_PARSES).isEqualTo(4);
        assertThat(Settings.defaults().parseTimeoutMillis()).isEqualTo(30_000);
        assertThat(Settings.defaults().maxConcurrentParses()).isEqualTo(4);
    }

    @Test
    void nonPositiveParseSettingsAreRejected() {
        assertThatThrownBy(() -> settings(0, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("parseTimeoutMillis must be positive, got 0");
        assertThatThrownBy(() -> settings(-5, 1)).hasMessageContaining("parseTimeoutMillis must be positive");
        assertThatThrownBy(() -> settings(1, 0)).hasMessageContaining("maxConcurrentParses must be positive");
        assertThatThrownBy(() -> settings(1, -1)).hasMessageContaining("maxConcurrentParses must be positive");
        assertThat(settings(1, 1)).isNotNull();
    }
}
