/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

/**
 * The parse bound (parse-timeout, max-concurrent-parses): a parse that takes too long fails the call and is stopped, N
 * concurrent callers never run more parses than there are slots, and a slot is given back exactly once on every path.
 * The slow step is a probe that runs first on the parse thread, so the tests are deterministic; the parse behind it
 * is the real PDFBox one.
 */
class ParseBoundTest {

    private static final PdfService GENERATOR = PdfService.withDefaults();

    private static byte[] pdf() {
        return GENERATOR
                .generate("<p>bounded</p>", null, Map.of(), null, null, null, null)
                .bytes();
    }

    private static PdfService.Settings settings(long timeoutMillis, int concurrent) {
        return new PdfService.Settings(
                PageSize.A4,
                20,
                false,
                FontConfig.builtIn(),
                50L << 20,
                500,
                50,
                100L << 20,
                10_000_000,
                5_000_000,
                timeoutMillis,
                concurrent);
    }

    private static PdfService service(long timeoutMillis, int concurrent, ExecutorService executor, Runnable probe) {
        PdfService.Settings settings = settings(timeoutMillis, concurrent);
        return executor == null
                ? new PdfService(settings, TemplateRegistry.empty(), defaultExecutor(), probe)
                : new PdfService(settings, TemplateRegistry.empty(), executor, probe);
    }

    private static ExecutorService defaultExecutor() {
        return Executors.newCachedThreadPool(r -> {
            Thread thread = new Thread(r, "test-pdf-parse");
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

    private static void await(BooleanSupplier condition) {
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(condition::getAsBoolean);
    }

    /** An executor that holds every task until the test runs it. */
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

    // ---- the timeout

    @Test
    void aSlowExtractionFailsWithTheParseTimeoutAndTheParseIsStopped() throws Exception {
        byte[] document = pdf();
        try (PdfService service = service(100, 2, null, slowUntilInterrupted())) {
            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The text extraction of 'document' took longer than the parse timeout of 100 ms"
                            + " (parse-timeout)");
            // the interrupted parse stops at its first check and the slot comes back
            await(() -> service.availableParseSlots() == 2);
        }
    }

    @Test
    void aSlowMergeFailsWithTheParseTimeoutAndTheParseIsStopped() throws Exception {
        byte[] document = pdf();
        try (PdfService service = service(100, 1, null, slowUntilInterrupted())) {
            assertThatThrownBy(() -> service.merge(List.of(document, document)))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The merge of 'documents' took longer than the parse timeout of 100 ms"
                            + " (parse-timeout)");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void aParseThatIsCancelledStopsAtItsNextCheckInsteadOfProducingAResult() throws Exception {
        byte[] document = pdf();
        // the probe marks the parse thread as cancelled, as the timeout does; the real parse must refuse to go on
        Runnable cancelled = () -> Thread.currentThread().interrupt();
        try (PdfService service = service(30_000, 1, null, cancelled)) {
            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage(
                            "The parse was cancelled because the parse timeout of 30000 ms elapsed (parse-timeout)");
            assertThatThrownBy(() -> service.merge(List.of(document, document)))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage(
                            "The parse was cancelled because the parse timeout of 30000 ms elapsed (parse-timeout)");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void theCheckNamesTheCauseOfTheCancellation() {
        PdfService service = service(1_000, 1, null, () -> {});
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(service::checkInterrupted)
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The parse was cancelled because the parse timeout of 1000 ms elapsed (parse-timeout)");
            service.close();
            assertThatThrownBy(service::checkInterrupted)
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The parse was cancelled because the PDF service was closed");
        } finally {
            // clear the flag again so that it does not leak into other tests
            Thread.interrupted();
        }
    }

    // ---- every cooperative check pinned on its own: deleting any single one turns one of these red

    private static byte[] blankPage() throws java.io.IOException {
        try (org.apache.pdfbox.pdmodel.PDDocument document = new org.apache.pdfbox.pdmodel.PDDocument()) {
            org.apache.pdfbox.pdmodel.PDPage page = new org.apache.pdfbox.pdmodel.PDPage();
            document.addPage(page);
            // a content stream without any text: the stripper only visits pages that have contents
            new org.apache.pdfbox.pdmodel.PDPageContentStream(document, page).close();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void thePageCheckOfTheExtractionStopsABlankDocumentThatWritesNoText() throws Exception {
        byte[] blank = blankPage();
        try (PdfService service = service(1_000, 1, null, () -> {})) {
            assertThat(service.extractText(blank, null, null, null, false).pages())
                    .isEqualTo(1);
            Thread.currentThread().interrupt();
            try {
                // no text is written, so only the per-page check can stop it
                assertThatThrownBy(() -> service.extract(blank, null, null, null, false))
                        .isInstanceOf(PdfOperationException.class)
                        .hasMessageContaining("The parse was cancelled");
            } finally {
                Thread.interrupted();
            }
        }
    }

    @Test
    void theTextWriterChecksTheCancellationOnEveryWrite() {
        try (PdfService service = service(1_000, 1, null, () -> {})) {
            PdfService.BoundedTextWriter writer = service.new BoundedTextWriter(100);
            writer.write(new char[] {'a'}, 0, 1);
            Thread.currentThread().interrupt();
            try {
                assertThatThrownBy(() -> writer.write(new char[] {'b'}, 0, 1))
                        .isInstanceOf(PdfOperationException.class)
                        .hasMessageContaining("The parse was cancelled");
            } finally {
                Thread.interrupted();
            }
            assertThat(writer.toString()).isEqualTo("a");
        }
    }

    @Test
    void theMergeChecksTheCancellationBeforeEachDocumentAndBeforeTheMergeStep() {
        try (PdfService service = service(1_000, 1, null, () -> {})) {
            Thread.currentThread().interrupt();
            try {
                // an unreadable first document: without the per-document check it would fail as unreadable instead
                assertThatThrownBy(() -> service.mergeAll(List.of(new byte[] {1, 2, 3})))
                        .isInstanceOf(PdfOperationException.class)
                        .hasMessageContaining("The parse was cancelled");
                // no document: only the check before the merge step is left
                assertThatThrownBy(() -> service.mergeAll(List.of()))
                        .isInstanceOf(PdfOperationException.class)
                        .hasMessageContaining("The parse was cancelled");
            } finally {
                Thread.interrupted();
            }
        }
    }

    // ---- one deadline

    @Test
    void theWaitForASlotAndTheParseShareOneDeadline() throws Exception {
        byte[] document = pdf();
        long timeout = 1_000;
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Runnable probe = () -> {
            if (calls.incrementAndGet() == 1) {
                started.countDown();
                while (true) {
                    try {
                        release.await();
                        throw new IllegalStateException("holder done");
                    } catch (InterruptedException ignored) {
                        // keeps the slot like a parse that ignores the cancellation
                    }
                }
            }
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try (PdfService service = service(timeout, 1, null, probe)) {
            caller.submit(() -> service.extractText(document, null, null, null, false));
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            // the slot comes free after 60 % of the timeout
            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(timeout * 6 / 10);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                release.countDown();
            });
            long start = System.nanoTime();
            releaser.start();
            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessageContaining("(parse-timeout)");
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            // a clock that restarted after the slot wait would take about 1.6 times the timeout
            assertThat(elapsedMillis).isLessThan(timeout * 3 / 2);
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    // ---- the error mapping

    @Test
    void theErrorMappingNamesTheSubjectAndRethrowsOtherErrors() {
        assertThat(PdfService.failed("merge", "documents", new OutOfMemoryError("SENSITIVE-MARKER")))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageStartingWith("The merge of 'documents' ran out of heap")
                .hasMessageNotContaining("SENSITIVE-MARKER");
        assertThat(PdfService.failed("text extraction", "document", new StackOverflowError()))
                .isInstanceOf(PdfOperationException.class)
                .hasMessageStartingWith("The text extraction of 'document' ran out of stack");
        AssertionError unsound = new AssertionError("unsound");
        assertThatThrownBy(() -> PdfService.failed("merge", "documents", unsound))
                .isSameAs(unsound);
        PdfOperationException own = new PdfOperationException("own");
        assertThat(PdfService.failed("merge", "documents", own)).isSameAs(own);
        // a library RuntimeException is wrapped without its message
        assertThat(PdfService.failed("merge", "documents", new IllegalStateException("SENSITIVE-MARKER")))
                .isInstanceOf(PdfOperationException.class)
                .hasMessage("The merge failed (IllegalStateException)")
                .hasMessageNotContaining("SENSITIVE-MARKER");
    }

    // ---- the submit

    @Test
    void anExecutorThatFailsToStartAThreadDoesNotLeakTheSlot() {
        ExecutorService broken = new HeldExecutor() {
            @Override
            public void execute(Runnable command) {
                throw new OutOfMemoryError("unable to create native thread");
            }
        };
        byte[] document = pdf();
        try (PdfService service = service(1_000, 2, broken, () -> {})) {
            for (int i = 0; i < 5; i++) {
                assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                        .isInstanceOf(PdfOperationException.class)
                        .hasMessage("The parse thread for the text extraction could not be started")
                        .hasRootCauseInstanceOf(OutOfMemoryError.class);
            }
            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    @Test
    void aWaitForASlotThatNeverComesFailsLoudlyAndTheRunningParseKeepsItsSlot() throws Exception {
        byte[] document = pdf();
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
        try (PdfService service = service(150, 1, null, blocking)) {
            Future<?> first = caller.submit(() -> service.extractText(document, null, null, null, false));
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessageContaining("No parse slot became free within 150 ms: 1 parses are running")
                    .hasMessageContaining("(max-concurrent-parses)");
            // the first call timed out as well, but its parse ignores the cancellation and still holds the slot
            assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(PdfOperationException.class)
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
        byte[] document = pdf();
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
        try (PdfService service = service(30_000, slots, null, counting)) {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> service.extractText(document, null, null, null, false)
                        .text()
                        .trim()));
            }
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo("bounded");
            }
            assertThat(together.getCount()).isZero();
            assertThat(maxInFlight.get()).isEqualTo(slots);
            await(() -> service.availableParseSlots() == slots);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void extractionsAndMergesShareTheSameSlots() throws Exception {
        byte[] document = pdf();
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
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try (PdfService service = service(30_000, 1, null, counting)) {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(
                        i % 2 == 0
                                ? pool.submit(() -> service.extractText(document, null, null, null, false))
                                : pool.submit(() -> service.merge(List.of(document, document))));
            }
            for (Future<?> result : results) {
                result.get(30, TimeUnit.SECONDS);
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
        byte[] document = pdf();
        try (PdfService service = service(50, 2, executor, probed::incrementAndGet)) {
            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The text extraction of 'document' took longer than the parse timeout of 50 ms"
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
        byte[] document = pdf();
        try (PdfService service = service(30, 3, executor, () -> {})) {
            for (int i = 0; i < 10; i++) {
                assertThatThrownBy(() -> service.merge(List.of(document, document)))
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
        byte[] document = pdf();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Boolean> interruptFlagKept = new AtomicReference<>();
        try (PdfService service = service(30_000, 2, executor, () -> {})) {
            Thread caller = new Thread(() -> {
                try {
                    service.extractText(document, null, null, null, false);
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
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessage("The text extraction was interrupted");
            assertThat(interruptFlagKept.get()).isTrue();
            assertThat(service.availableParseSlots()).isEqualTo(2);
            executor.runHeld();
            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    @Test
    void aFailedParseGivesItsSlotBackAndAnOutOfMemoryErrorFailsTheCallLoudly() throws Exception {
        byte[] document = pdf();
        Runnable explode = () -> {
            throw new OutOfMemoryError("SENSITIVE-MARKER");
        };
        try (PdfService service = service(5_000, 1, null, explode)) {
            assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessageContaining("ran out of heap")
                    .hasMessageNotContaining("SENSITIVE-MARKER");
            await(() -> service.availableParseSlots() == 1);
        }
        try (PdfService service = service(5_000, 1, null, () -> {})) {
            assertThatThrownBy(() -> service.extractText(new byte[] {1, 2, 3}, null, null, null, false))
                    .isInstanceOf(PdfOperationException.class)
                    .hasMessageContaining("cannot be read as a PDF");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void aClosedServiceRefusesParsesAndReleasesItsSlot() {
        PdfService service = service(1_000, 1, null, () -> {});
        service.close();
        service.close();
        byte[] document = pdf();
        assertThatThrownBy(() -> service.extractText(document, null, null, null, false))
                .isInstanceOf(PdfOperationException.class)
                .hasMessage("The PDF service is closed");
        assertThat(service.availableParseSlots()).isEqualTo(1);
    }

    // ---- settings

    @Test
    void aHugeTimeoutLetsANormalParseSucceedInsteadOfTimingOutAtOnce() {
        byte[] document = pdf();
        for (long timeout : new long[] {Long.MAX_VALUE, Long.MAX_VALUE / 1_000_000 + 1}) {
            try (PdfService service = service(timeout, 1, null, () -> {})) {
                assertThat(service.extractText(document, null, null, null, false)
                                .text())
                        .contains("bounded");
                assertThat(service.merge(List.of(document, document)).pages()).isEqualTo(2);
            }
        }
    }

    @Test
    void theDefaultsAreThirtySecondsAndFourParses() {
        assertThat(PdfService.Settings.defaults().parseTimeoutMillis()).isEqualTo(30_000);
        assertThat(PdfService.Settings.defaults().maxConcurrentParses()).isEqualTo(4);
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
