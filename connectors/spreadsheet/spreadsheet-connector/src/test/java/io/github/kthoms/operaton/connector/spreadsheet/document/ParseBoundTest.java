/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.ordersWorkbook;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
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
import org.slf4j.LoggerFactory;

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
    static class HeldExecutor extends AbstractExecutorService {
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
        try (SpreadsheetService service = service(1000, 2, blockUntilInterrupted(started, interrupted))) {
            long begin = System.nanoTime();
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage(
                            "The read of 'document' took longer than the parse timeout of 1000 ms, waiting for a slot included (parse-timeout)");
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
        try (SpreadsheetService service = service(1000, 1, blockUntilInterrupted(new AtomicInteger(), interrupted))) {
            assertThatThrownBy(() -> service.read(ordersWorkbook(), SpreadsheetService.ReadRequest.of(Format.XLSX)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessageContaining(
                            "took longer than the parse timeout of 1000 ms, waiting for a slot included (parse-timeout)");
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
                    .hasMessage(
                            "The read was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
            assertThatThrownBy(() -> XlsxCodec.read(xlsx, null, settings))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage(
                            "The read was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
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
        try (SpreadsheetService service = service(1000, 1, step)) {
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .hasMessageContaining(
                            "took longer than the parse timeout of 1000 ms, waiting for a slot included (parse-timeout)");
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(service.availableParseSlots()).isZero();

            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage(
                            "No parse slot became free within 1000 ms: 1 parses are running (max-concurrent-parses)");
            assertThat(service.availableParseSlots()).isZero();

            release.countDown();
            assertSlotsFree(service, 1);
        }
        // a real read runs under the default timeout, never under a sub-second one
        try (SpreadsheetService real = service(Settings.DEFAULT_PARSE_TIMEOUT_MILLIS, 1, () -> {})) {
            assertThat(real.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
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
                    .hasMessage(
                            "The read of 'document' took longer than the parse timeout of 50 ms, waiting for a slot included (parse-timeout)");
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
                        .hasMessageContaining(
                                "took longer than the parse timeout of 30 ms, waiting for a slot included");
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
    void aClosedServiceFailsTheRead() {
        SpreadsheetService service = new SpreadsheetService(settings(1000, 2));
        service.close();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("The spreadsheet service is closed");
        }
    }

    @Test
    void closingTheServiceWakesACallerThatWaitsForASlot() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Runnable stubborn = () -> {
            holding.countDown();
            while (release.getCount() > 0) {
                try {
                    release.await(60, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // ignored on purpose: a read that cannot be stopped
                }
            }
        };
        ExecutorService callers = Executors.newFixedThreadPool(2);
        // a long timeout: the waiter must not learn about the close from its own timeout
        try (SpreadsheetService service = service(60_000, 1, stubborn)) {
            Future<?> holder = callers.submit(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)));
            assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
            Future<?> waiter = callers.submit(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)));
            Awaitility.await()
                    .pollDelay(Duration.ofMillis(200))
                    .atMost(Duration.ofSeconds(5))
                    .until(() -> !waiter.isDone());

            long begin = System.nanoTime();
            service.close();

            assertThatThrownBy(() -> waiter.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(SpreadsheetOperationException.class)
                    .cause()
                    .hasMessage("The spreadsheet service is closed");
            assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(10));
            release.countDown();
            // the read that was running finishes normally once it is let go
            assertThat(holder.get(10, TimeUnit.SECONDS)).isNotNull();
        } finally {
            release.countDown();
            callers.shutdownNow();
        }
    }

    @Test
    void closeIsOnceOnlyAndDoesNotOverflowThePermits() {
        SpreadsheetService service = new SpreadsheetService(settings(1000, 2));
        service.close();
        int afterFirst = service.availableParseSlots();
        for (int i = 0; i < 5000; i++) {
            service.close();
        }
        assertThat(service.availableParseSlots()).isEqualTo(afterFirst).isPositive();
    }

    @Test
    void everyOperationOfAClosedServiceFailsAsClosed() {
        SpreadsheetService service = new SpreadsheetService(settings(1000, 2));
        service.close();
        assertThatThrownBy(() -> service.write(
                        SpreadsheetService.WriteRequest.of(Format.CSV, List.of(java.util.Map.of("a", 1)))))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The spreadsheet service is closed");
    }

    @Test
    void noWarnWhenTheClaimWasLostButTheFutureIsAlreadyDone() {
        Logger logger = (Logger) LoggerFactory.getLogger(SpreadsheetService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (SpreadsheetService service = new SpreadsheetService(settings(1000, 2))) {
            AtomicBoolean claimed = new AtomicBoolean(true);
            service.giveUp(java.util.concurrent.CompletableFuture.completedFuture("done"), claimed, "test");
            assertThat(appender.list).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void theWarnAfterCloseDoesNotPrintTheInflatedSlotCount() {
        Logger logger = (Logger) LoggerFactory.getLogger(SpreadsheetService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        SpreadsheetService service = new SpreadsheetService(settings(1000, 2));
        service.close();
        try {
            service.giveUp(new java.util.concurrent.CompletableFuture<String>(), new AtomicBoolean(true), "test");
            assertThat(appender.list)
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("the service is closing")
                            .doesNotContain("parse slots are free"));
        } finally {
            logger.detachAppender(appender);
        }
    }

    // ---- one deadline for the slot wait and the read (F13)

    @Test
    void theSlotWaitAndTheReadShareOneDeadline() throws Exception {
        long timeout = 1500;
        long held = timeout * 6 / 10;
        CountDownLatch holdRead = new CountDownLatch(1);
        CountDownLatch holding = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Runnable step = () -> {
            if (calls.incrementAndGet() == 1) {
                holding.countDown();
                try {
                    holdRead.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else {
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (SpreadsheetService service = service(timeout, 1, step)) {
            Future<?> first = pool.submit(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)));
            assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
            // free the only slot after ~60% of the timeout: the second call then waits for it and reads
            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(held);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                holdRead.countDown();
            });
            releaser.start();
            long begin = System.nanoTime();
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage(
                            "The read of 'document' took longer than the parse timeout of 1500 ms, waiting for a slot included (parse-timeout)");
            Duration elapsed = Duration.ofNanos(System.nanoTime() - begin);
            // One deadline: the call ends at about the timeout T. A split clock (a fresh timeout for the read after
            // the slot wait) would end it at held + T. The bound sits halfway between the two, with a margin
            // above T on a slow runner.
            assertThat(elapsed)
                    .isGreaterThanOrEqualTo(Duration.ofMillis(timeout - 100))
                    .isLessThan(Duration.ofMillis(timeout + held / 2));
            assertThat(first.get(10, TimeUnit.SECONDS)).isNotNull();
            releaser.join();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aHugeParseTimeoutDoesNotOverflowTheDeadline() {
        try (SpreadsheetService service = service(Long.MAX_VALUE, 1, () -> {})) {
            assertThat(service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
                            .rows())
                    .hasSize(2);
            assertSlotsFree(service, 1);
        }
        try (SpreadsheetService service = service(Long.MAX_VALUE / 1_000_000 + 1, 1, () -> {})) {
            assertThat(service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV))
                            .rows())
                    .hasSize(2);
        }
    }

    // ---- a submit that fails leaks no permit (F2)

    @Test
    void aSubmitThatThrowsAnErrorGivesTheSlotBackAndTheErrorReachesTheCaller() {
        InternalError boom = new InternalError("unable to create native thread");
        ExecutorService failing = new HeldExecutor() {
            @Override
            public synchronized void execute(Runnable command) {
                throw boom;
            }
        };
        try (SpreadsheetService service = new SpreadsheetService(settings(1000, 2), failing, () -> {})) {
            for (int i = 0; i < 5; i++) {
                // rethrown unchanged: the same Error, never wrapped
                assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                        .isSameAs(boom);
            }
            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    // ---- a read that keeps its slot is logged (F3)

    @Test
    void aGivenUpReadThatHadStartedLogsAWarningWithTheSlotCount() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(SpreadsheetService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        CountDownLatch release = new CountDownLatch(1);
        Runnable stubborn = () -> {
            while (release.getCount() > 0) {
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // ignored on purpose: a read that cannot be stopped
                }
            }
        };
        try (SpreadsheetService service = service(1000, 2, stubborn)) {
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .hasMessageContaining("parse-timeout");
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .singleElement()
                    .satisfies(event -> assertThat(event.getFormattedMessage())
                            .contains("timeout of 1000 ms")
                            .contains("keeps its parse slot until it ends")
                            .contains("1 of 2 parse slots are free")
                            .doesNotContain("bolt"));
            release.countDown();
            assertSlotsFree(service, 2);
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aGivenUpReadThatNeverStartedLogsNoWarning() {
        Logger logger = (Logger) LoggerFactory.getLogger(SpreadsheetService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (SpreadsheetService service = new SpreadsheetService(settings(30, 1), new HeldExecutor(), () -> {})) {
            assertThatThrownBy(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)))
                    .hasMessageContaining("parse-timeout");
            assertThat(appender.list).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }

    // ---- the error mapping (F14)

    @Test
    void theErrorMappingOfAFailedRead() {
        assertThat(SpreadsheetService.failed(new StackOverflowError(), false))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The document is nested too deeply to be read (the read ran out of stack)")
                .hasCauseInstanceOf(SpreadsheetOperationException.LibraryFailure.class);
        assertThat(SpreadsheetService.failed(new OutOfMemoryError("secret content"), false))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("the read ran out of heap")
                .hasMessageContaining("max-concurrent-parses")
                .hasMessageNotContaining("secret content");
        // a RuntimeException passes through unwrapped: the codecs' messages and the types callers catch stay
        IllegalStateException state = new IllegalStateException("kept");
        assertThat(SpreadsheetService.failed(state, false)).isSameAs(state);
        SpreadsheetOperationException operation = new SpreadsheetOperationException("Row 2, column A");
        assertThat(SpreadsheetService.failed(operation, false)).isSameAs(operation);
        // any other Error is thrown as it is
        AssertionError unsound = new AssertionError("unsound");
        assertThatThrownBy(() -> SpreadsheetService.failed(unsound, false)).isSameAs(unsound);
        // a checked exception is a library failure with the original class named
        assertThat(SpreadsheetService.failed(new java.io.IOException("document text"), false))
                .hasMessage("The read failed (IOException)");
    }

    @Test
    void aCancellationNamesItsCause() {
        assertThat(SpreadsheetService.failed(new Cancellation.Cancelled(), false))
                .hasMessage(
                        "The read was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
        assertThat(SpreadsheetService.failed(new Cancellation.Cancelled(), true))
                .hasMessage("The read was cancelled (the service was closed)");
    }

    @Test
    void closingTheServiceCancelsARunningReadAndSaysSo() throws Exception {
        CountDownLatch running = new CountDownLatch(1);
        Runnable step = () -> {
            running.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (SpreadsheetService service = service(30_000, 1, step)) {
            Future<?> call = pool.submit(() -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)));
            assertThat(running.await(5, TimeUnit.SECONDS)).isTrue();
            service.close();
            assertThatThrownBy(() -> call.get(10, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(SpreadsheetOperationException.class)
                    .cause()
                    .hasMessage("The read was cancelled (the service was closed)");
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- every cooperative check pinned on its own (F12)

    private static void assertCheckStopsTheRead(String site, Runnable read) {
        AtomicBoolean seen = new AtomicBoolean();
        Cancellation.observer = reached -> {
            if (reached.equals(site)) {
                seen.set(true);
                // the call gave up exactly here
                Thread.currentThread().interrupt();
            }
        };
        try {
            assertThatThrownBy(read::run)
                    .as(site)
                    .isInstanceOf(Cancellation.Cancelled.class)
                    .hasMessage(
                            "The read was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
            assertThat(seen).as(site + " reached").isTrue();
        } finally {
            Cancellation.observer = null;
            Thread.interrupted();
        }
    }

    @Test
    void everyCheckSiteStopsTheReadOnItsOwn() {
        Settings settings = settings(30_000, 1);
        byte[] xlsx = ordersWorkbook();
        assertCheckStopsTheRead(
                Cancellation.CSV_ROWS,
                () -> CsvCodec.read(CSV, java.nio.charset.StandardCharsets.UTF_8, ',', settings));
        assertCheckStopsTheRead(Cancellation.ZIP_CHUNKS, () -> XlsxCodec.read(xlsx, null, settings));
        assertCheckStopsTheRead(Cancellation.XLSX_ROWS, () -> XlsxCodec.read(xlsx, null, settings));
        // the loop that builds the maps sits behind the codecs: the interrupt arrives only once it is reached
        try (SpreadsheetService service = service(30_000, 1, () -> {})) {
            assertCheckStopsTheRead(
                    Cancellation.ASSEMBLE_ROWS, () -> service.read(CSV, SpreadsheetService.ReadRequest.of(Format.CSV)));
            assertCheckStopsTheRead(
                    Cancellation.ASSEMBLE_ROWS,
                    () -> service.read(xlsx, SpreadsheetService.ReadRequest.of(Format.XLSX)));
            assertSlotsFree(service, 1);
        }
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
        assertThatThrownBy(() -> settings(1, 0)).hasMessageContaining("maxConcurrentParses must be between 1 and 1000");
        assertThatThrownBy(() -> settings(1, -1))
                .hasMessageContaining("maxConcurrentParses must be between 1 and 1000");
        assertThat(settings(1, 1)).isNotNull();
    }
}
