/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/**
 * The parse bound (parse-timeout, max-concurrent-parses): a parse that takes too long fails the call and is stopped, N
 * concurrent callers never run more parses than there are slots, and a slot is given back exactly once on every path.
 * The slow step is a probe that runs first on the parse thread, so the tests are deterministic; the parse behind it
 * is the real PDFBox and XML one.
 */
class ParseBoundTest {

    private static final EInvoiceService GENERATOR = EInvoiceService.withDefaults();
    private static final byte[] XML = Samples.fixture("xrechnung-ubl.xml");
    private static final byte[] PDF = GENERATOR
            .createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true)
            .pdf();

    private static Settings settings(long timeoutMillis, int concurrent) {
        return new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 32, 1_000_000, 10_000, timeoutMillis, concurrent);
    }

    private static EInvoiceService service(
            long timeoutMillis, int concurrent, ExecutorService executor, Runnable probe) {
        return new EInvoiceService(
                settings(timeoutMillis, concurrent), executor == null ? defaultExecutor() : executor, probe);
    }

    private static ExecutorService defaultExecutor() {
        return Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r, "test-einvoice-parse");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Waits for the interrupt of the timeout and keeps the interrupt flag, like a parser that polls it. */
    private static Runnable slowUntilInterrupted() {
        return () -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("condition not met within 10 seconds");
            }
            Thread.sleep(10);
        }
    }

    /** An executor that holds every task until the test runs it. */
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

    // ---- the timeout, at every entry point that reads an untrusted document

    @Test
    void aSlowReadOfAPdfOrXmlFailsWithTheParseTimeoutAndTheParseIsStopped() throws Exception {
        try (EInvoiceService service = service(100, 2, null, slowUntilInterrupted())) {
            for (byte[] document : List.of(PDF, XML)) {
                assertThatThrownBy(() -> service.parse(document))
                        .isInstanceOf(EInvoiceOperationException.class)
                        .isNotInstanceOf(EInvoiceDataException.class)
                        .hasMessage("The read of the document took longer than the parse timeout of 100 ms"
                                + " (parse-timeout)");
            }
            // the interrupted parse stops at its first check and the slot comes back
            await(() -> service.availableParseSlots() == 2);
        }
    }

    @Test
    void aSlowValidationFailsLoudlyInsteadOfBecomingASyntaxFinding() throws Exception {
        try (EInvoiceService service = service(100, 1, null, slowUntilInterrupted())) {
            for (byte[] document : List.of(PDF, XML)) {
                assertThatThrownBy(() -> service.validate(document))
                        .isInstanceOf(EInvoiceOperationException.class)
                        .isNotInstanceOf(EInvoiceDataException.class)
                        .hasMessage("The validation of the document took longer than the parse timeout of 100 ms"
                                + " (parse-timeout)");
            }
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void aSlowEmbeddingInABasePdfFailsWithTheParseTimeout() throws Exception {
        try (EInvoiceService service = service(100, 1, null, slowUntilInterrupted())) {
            assertThatThrownBy(() -> service.createPdf(Samples.invoice(), PDF, Profile.EN16931, "EN", true))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The embedding of the document took longer than the parse timeout of 100 ms"
                            + " (parse-timeout)");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void aParseThatIsCancelledStopsAtItsNextCheckInsteadOfProducingAResult() throws Exception {
        // the probe marks the parse thread as cancelled, as the timeout does; the real parse must refuse to go on
        Runnable cancelled = () -> Thread.currentThread().interrupt();
        try (EInvoiceService service = service(30_000, 1, null, cancelled)) {
            for (byte[] document : List.of(PDF, XML)) {
                assertThatThrownBy(() -> service.parse(document))
                        .isInstanceOf(EInvoiceOperationException.class)
                        .hasMessage("The parse was cancelled");
                assertThatThrownBy(() -> service.validate(document))
                        .isInstanceOf(EInvoiceOperationException.class)
                        .hasMessage("The parse was cancelled");
            }
            assertThatThrownBy(() -> service.createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The parse was cancelled");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void theCheckThrowsWhenTheThreadIsInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(EInvoiceService::checkInterrupted)
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The parse was cancelled");
        } finally {
            // clear the flag again so that it does not leak into other tests
            Thread.interrupted();
        }
    }

    @Test
    void aWaitForASlotThatNeverComesFailsLoudlyAndTheRunningParseKeepsItsSlot() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Runnable blocking = () -> {
            if (calls.incrementAndGet() == 1) {
                started.countDown();
                while (true) {
                    try {
                        release.await();
                        return;
                    } catch (InterruptedException ignored) {
                        // a parse that ignores the cancellation, like a hostile document
                    }
                }
            }
        };
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try (EInvoiceService service = service(150, 1, null, blocking)) {
            Future<?> first = caller.submit(() -> service.parse(XML));
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.parse(XML))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageContaining("No parse slot became free within the parse timeout of 150 ms")
                    .hasMessageContaining("(max-concurrent-parses)");
            // the first call timed out as well, but its parse ignores the cancellation and still holds the slot
            assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(EInvoiceOperationException.class)
                    .hasMessageContaining("parse-timeout");
            assertThat(service.availableParseSlots()).isZero();

            release.countDown();
            await(() -> service.availableParseSlots() == 1);
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    // ---- the cap

    @Test
    void manyConcurrentCallersNeverRunMoreParsesThanThereAreSlotsAndAllOfThemFinish() throws Exception {
        int slots = 2;
        int callers = 8;
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        CountDownLatch together = new CountDownLatch(slots);
        Runnable counting = () -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                together.countDown();
                // holds the parse until the expected number of parses run together, then a short overlap window
                together.await(5, TimeUnit.SECONDS);
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try (EInvoiceService service = service(30_000, slots, null, counting)) {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> service.parse(XML).invoice().number()));
            }
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isNotBlank();
            }
            assertThat(together.getCount()).isZero();
            assertThat(maxInFlight.get()).isEqualTo(slots);
            await(() -> service.availableParseSlots() == slots);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void readsValidationsAndEmbeddingsShareTheSameSlots() throws Exception {
        AtomicInteger inFlight = new AtomicInteger();
        AtomicInteger maxInFlight = new AtomicInteger();
        Runnable counting = () -> {
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
        };
        ExecutorService pool = Executors.newFixedThreadPool(9);
        try (EInvoiceService service = service(60_000, 1, null, counting)) {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < 9; i++) {
                results.add(
                        switch (i % 3) {
                            case 0 -> pool.submit(() -> service.parse(PDF));
                            case 1 -> pool.submit(() -> service.validate(XML));
                            default ->
                                pool.submit(
                                        () -> service.createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true));
                        });
            }
            for (Future<?> result : results) {
                result.get(60, TimeUnit.SECONDS);
            }
            assertThat(maxInFlight.get()).isEqualTo(1);
            await(() -> service.availableParseSlots() == 1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- the slot is given back on every path

    @Test
    void aCallThatTimesOutBeforeItsTaskStartedGivesItsSlotBackAndTheTaskNeverRunsLater() {
        HeldExecutor executor = new HeldExecutor();
        AtomicInteger probed = new AtomicInteger();
        try (EInvoiceService service = service(50, 2, executor, probed::incrementAndGet)) {
            assertThatThrownBy(() -> service.parse(PDF))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The read of the document took longer than the parse timeout of 50 ms"
                            + " (parse-timeout)");
            assertThat(executor.heldCount()).isEqualTo(1);
            assertThat(service.availableParseSlots()).isEqualTo(2);

            // the pool thread finally gets to the cancelled task: it must neither parse nor release a second time
            executor.runHeld();

            assertThat(service.availableParseSlots()).isEqualTo(2);
            assertThat(probed).hasValue(0);
        }
    }

    @Test
    void everySlotComesBackWhenManyCallsTimeOutBeforeTheirTasksStart() {
        HeldExecutor executor = new HeldExecutor();
        try (EInvoiceService service = service(30, 3, executor, () -> {})) {
            for (int i = 0; i < 10; i++) {
                assertThatThrownBy(() -> service.validate(XML))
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
        AtomicReference<Boolean> interruptFlagKept = new AtomicReference<>();
        try (EInvoiceService service = service(30_000, 2, executor, () -> {})) {
            Thread caller = new Thread(() -> {
                try {
                    service.parse(XML);
                } catch (Throwable t) {
                    failure.set(t);
                    interruptFlagKept.set(Thread.currentThread().isInterrupted());
                }
            });
            caller.start();
            await(() -> executor.heldCount() == 1);
            assertThat(service.availableParseSlots()).isEqualTo(1);

            caller.interrupt();
            caller.join(10_000);

            assertThat(failure.get())
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The read was interrupted");
            assertThat(interruptFlagKept.get()).isTrue();
            assertThat(service.availableParseSlots()).isEqualTo(2);
            executor.runHeld();
            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    @Test
    void aFailedParseGivesItsSlotBackAndAnOutOfMemoryErrorFailsTheCallLoudly() throws Exception {
        Runnable explode = () -> {
            throw new OutOfMemoryError("SENSITIVE-MARKER");
        };
        try (EInvoiceService service = service(5_000, 1, null, explode)) {
            assertThatThrownBy(() -> service.parse(XML))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageContaining("ran out of heap")
                    .hasMessageNotContaining("SENSITIVE-MARKER");
            await(() -> service.availableParseSlots() == 1);
        }
        try (EInvoiceService service = service(5_000, 1, null, () -> {})) {
            assertThatThrownBy(() -> service.parse(new byte[] {1, 2, 3}))
                    .isInstanceOf(EInvoiceDataException.class)
                    .hasMessageContaining("neither a PDF nor XML");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void aClosedServiceRefusesParsesAndReleasesItsSlot() {
        EInvoiceService service = service(1_000, 1, null, () -> {});
        service.close();
        service.close();
        assertThatThrownBy(() -> service.parse(XML))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessage("The E-Invoice service is closed");
        assertThat(service.availableParseSlots()).isEqualTo(1);
    }

    @Test
    void theResultOfAnUnboundedlyFastParseIsUnchanged() {
        try (EInvoiceService service = EInvoiceService.withDefaults()) {
            assertThat(service.parse(XML).invoice().number()).isNotBlank();
            assertThat(service.parse(PDF).invoice().number()).isEqualTo("RE-2026-0042");
            assertThat(service.validate(XML).format()).isEqualTo("XML");
            assertThat(service.availableParseSlots()).isEqualTo(Settings.DEFAULT_MAX_CONCURRENT_PARSES);
        }
    }

    // ---- settings

    @Test
    void theDefaultsAreThirtySecondsAndFourParses() {
        assertThat(Settings.defaults().parseTimeoutMillis()).isEqualTo(30_000);
        assertThat(Settings.defaults().maxConcurrentParses()).isEqualTo(4);
    }

    @Test
    void aTimeoutOrCapBelowOneIsRejected() {
        assertThatThrownBy(() -> settings(0, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("parseTimeoutMillis must be positive, got 0");
        assertThatThrownBy(() -> settings(-5, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("parseTimeoutMillis must be positive, got -5");
        assertThatThrownBy(() -> settings(1, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentParses must be positive, got 0");
        assertThatThrownBy(() -> settings(1, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentParses must be positive, got -1");
    }
}
