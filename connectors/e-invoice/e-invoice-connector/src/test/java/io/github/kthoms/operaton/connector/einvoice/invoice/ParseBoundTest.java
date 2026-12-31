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
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(condition::getAsBoolean);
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

    // ---- the timeout, at every entry point that reads an untrusted document

    @Test
    void aSlowReadOfAPdfOrXmlFailsWithTheParseTimeoutAndTheParseIsStopped() throws Exception {
        try (EInvoiceService service = service(100, 2, null, slowUntilInterrupted())) {
            for (byte[] document : List.of(PDF, XML)) {
                assertThatThrownBy(() -> service.parse(document))
                        .isInstanceOf(EInvoiceOperationException.class)
                        .isNotInstanceOf(EInvoiceDataException.class)
                        .hasMessage("The read of the document took longer than the parse timeout of 100 ms,"
                                + " waiting for a slot included (parse-timeout)");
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
                        .hasMessage("The validation of the document took longer than the parse timeout of 100 ms,"
                                + " waiting for a slot included (parse-timeout)");
            }
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void aSlowEmbeddingInABasePdfFailsWithTheParseTimeout() throws Exception {
        try (EInvoiceService service = service(100, 1, null, slowUntilInterrupted())) {
            assertThatThrownBy(() -> service.createPdf(Samples.invoice(), PDF, Profile.EN16931, "EN", true))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The embedding of the document took longer than the parse timeout of 100 ms,"
                            + " waiting for a slot included (parse-timeout)");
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
                        .hasMessageStartingWith("The parse was cancelled (");
                assertThatThrownBy(() -> service.validate(document))
                        .isInstanceOf(EInvoiceOperationException.class)
                        .hasMessageStartingWith("The parse was cancelled (");
            }
            assertThatThrownBy(() -> service.createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageStartingWith("The parse was cancelled (");
            await(() -> service.availableParseSlots() == 1);
        }
    }

    @Test
    void theCheckThrowsWhenTheThreadIsInterrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(EInvoiceService::checkInterrupted)
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageStartingWith("The parse was cancelled (");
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
                    .hasMessageContaining("No parse slot became free within 150 ms: 1 parses are running")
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

    @Test
    void theSlotWaitAndTheParseShareOneDeadline() throws Exception {
        CountDownLatch holderStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Runnable probe = () -> {
            if (calls.incrementAndGet() == 1) {
                holderStarted.countDown();
                while (true) {
                    try {
                        release.await();
                        return;
                    } catch (InterruptedException ignored) {
                        // holds the only slot, ignoring the cancellation
                    }
                }
            }
            slowUntilInterrupted().run();
        };
        ExecutorService caller = Executors.newSingleThreadExecutor();
        long timeoutMillis = 1_000;
        long holdMillis = 600;
        try (EInvoiceService service = service(timeoutMillis, 1, null, probe)) {
            caller.submit(() -> service.parse(XML));
            assertThat(holderStarted.await(10, TimeUnit.SECONDS)).isTrue();
            // the slot comes free after 60% of the timeout; the parse that then starts has only the rest
            Thread releaser = new Thread(() -> {
                try {
                    Thread.sleep(holdMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                release.countDown();
            });
            releaser.setDaemon(true);
            releaser.start();
            long start = System.nanoTime();
            assertThatThrownBy(() -> service.parse(XML))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The read of the document took longer than the parse timeout of 1000 ms,"
                            + " waiting for a slot included (parse-timeout)");
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            // one deadline: the call fails at about T (1000). A split clock (a fresh timeout for the parse once the
            // slot
            // came free) would fail at about H + T (1600), so the bound sits halfway between the two.
            assertThat(elapsedMillis).isGreaterThanOrEqualTo(timeoutMillis - 100);
            assertThat(elapsedMillis).isLessThan(timeoutMillis + holdMillis / 2);
        } finally {
            release.countDown();
            caller.shutdownNow();
        }
    }

    /** An executor whose submit fails with the given error, as a JVM that cannot create a thread does. */
    private static ExecutorService failingExecutor(Throwable failure) {
        return new HeldExecutor() {
            @Override
            public synchronized void execute(Runnable command) {
                if (failure instanceof Error error) {
                    throw error;
                }
                throw (RuntimeException) failure;
            }
        };
    }

    @Test
    void aSubmitThatFailsGivesTheSlotBackAndTheFailureGoesUpUnchanged() {
        for (Throwable failure : List.of(
                new OutOfMemoryError("unable to create native thread"), new IllegalStateException("broken pool"))) {
            try (EInvoiceService service = service(1_000, 1, failingExecutor(failure), () -> {})) {
                assertThatThrownBy(() -> service.parse(XML)).isSameAs(failure);
                assertThat(service.availableParseSlots()).isEqualTo(1);
                // a second call still finds the slot
                assertThatThrownBy(() -> service.parse(XML)).isSameAs(failure);
                assertThat(service.availableParseSlots()).isEqualTo(1);
            }
        }
    }

    @Test
    void aSubmitThatIsRejectedIsAClosedService() {
        try (EInvoiceService service = service(
                1_000,
                1,
                failingExecutor(new java.util.concurrent.RejectedExecutionException("shut down")),
                () -> {})) {
            assertThatThrownBy(() -> service.parse(XML))
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessage("The E-Invoice service is closed");
            assertThat(service.availableParseSlots()).isEqualTo(1);
        }
    }

    // ---- close wakes the callers that wait for a slot

    @Test
    void closeWakesACallerThatWaitsForASlotLongBeforeItsTimeout() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Runnable holding = () -> {
            started.countDown();
            while (true) {
                try {
                    release.await();
                    return;
                } catch (InterruptedException ignored) {
                    // keeps the only slot
                }
            }
        };
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try (EInvoiceService service = service(60_000, 1, null, holding)) {
            callers.submit(() -> service.parse(XML));
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            Future<?> waiting = callers.submit(() -> service.parse(XML));
            org.awaitility.Awaitility.await()
                    .atMost(Duration.ofSeconds(10))
                    .until(() -> service.availableParseSlots() == 0);
            // give the second caller time to block on the semaphore
            Thread.sleep(200);

            long start = System.nanoTime();
            service.close();

            assertThatThrownBy(() -> waiting.get(10, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(EInvoiceOperationException.class)
                    .hasRootCauseMessage("The E-Invoice service is closed");
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(5_000);
        } finally {
            release.countDown();
            callers.shutdownNow();
        }
    }

    // ---- the warning for a parse that keeps running

    private static List<String> warningsDuring(Runnable action) {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(EInvoiceService.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.stream()
                .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void aParseThatKeepsRunningAfterTheTimeoutIsLoggedAsWarning() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Runnable ignoring = () -> {
            while (true) {
                try {
                    release.await();
                    return;
                } catch (InterruptedException ignored) {
                    // a parse that ignores the cancellation
                }
            }
        };
        try (EInvoiceService service = service(1_000, 1, null, ignoring)) {
            List<String> warnings = warningsDuring(
                    () -> assertThatThrownBy(() -> service.parse(XML)).hasMessageContaining("parse-timeout"));
            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0))
                    .contains("read")
                    .contains("parse-timeout 1000 ms")
                    .contains("0 of 1 parse slots free")
                    .doesNotContain("RE-2026");
        } finally {
            release.countDown();
        }
    }

    @Test
    void noWarningWhenTheTaskAlreadyEndedWhenTheCallGivesUp() {
        // the claim is lost (the task ran) and the future is done, but the caller's wait timed out
        ExecutorService inline = new HeldExecutor() {
            @Override
            protected <T> java.util.concurrent.RunnableFuture<T> newTaskFor(java.util.concurrent.Callable<T> c) {
                return new java.util.concurrent.FutureTask<>(c) {
                    @Override
                    public T get(long timeout, TimeUnit unit) throws java.util.concurrent.TimeoutException {
                        run();
                        throw new java.util.concurrent.TimeoutException();
                    }
                };
            }
        };
        try (EInvoiceService service = service(1_000, 1, inline, () -> {})) {
            List<String> warnings = warningsDuring(
                    () -> assertThatThrownBy(() -> service.parse(XML)).hasMessageContaining("parse-timeout"));
            assertThat(warnings).isEmpty();
            assertThat(service.availableParseSlots()).isEqualTo(1);
        }
    }

    @Test
    void theWarningAfterCloseDoesNotPrintTheInflatedSlotCount() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Runnable ignoring = () -> {
            while (true) {
                try {
                    release.await();
                    return;
                } catch (InterruptedException ignored) {
                    // a parse that ignores the cancellation
                }
            }
        };
        ExecutorService closer = Executors.newSingleThreadExecutor();
        try (EInvoiceService service = service(1_000, 1, null, ignoring)) {
            closer.submit(() -> {
                Thread.sleep(300);
                service.close();
                return null;
            });
            List<String> warnings = warningsDuring(() -> assertThatThrownBy(() -> service.parse(XML)));
            assertThat(warnings).hasSize(1);
            assertThat(warnings.get(0)).contains("the service is closing").doesNotContain("parse slots free");
        } finally {
            release.countDown();
            closer.shutdownNow();
        }
    }

    @Test
    void closeIsOnceOnlyAndTheWakeUpPermitsAreReleasedOnce() {
        EInvoiceService service = service(1_000, 1, null, () -> {});
        service.close();
        int slots = service.availableParseSlots();
        for (int i = 0; i < 5_000; i++) {
            service.close();
        }
        assertThat(service.availableParseSlots()).isEqualTo(slots);
    }

    @Test
    void everyCreateOperationFailsAsClosedAfterClose() {
        EInvoiceService service = service(1_000, 1, null, () -> {});
        service.close();
        assertThatThrownBy(() -> service.createXml(Samples.invoice(), Profile.EN16931, true))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessage("The E-Invoice service is closed");
        assertThatThrownBy(() -> service.createPdf(Samples.invoice(), null, Profile.EN16931, "EN", true))
                .isInstanceOf(EInvoiceOperationException.class)
                .hasMessage("The E-Invoice service is closed");
    }

    @Test
    void noWarningWhenTheCallGaveUpBeforeItsParseStarted() {
        HeldExecutor executor = new HeldExecutor();
        try (EInvoiceService service = service(50, 1, executor, () -> {})) {
            List<String> warnings = warningsDuring(
                    () -> assertThatThrownBy(() -> service.parse(XML)).hasMessageContaining("parse-timeout"));
            assertThat(warnings).isEmpty();
        }
    }

    // ---- every cooperative check, pinned on its own

    /** The check sites; the observer cancels the parse when the named site is reached, which proves it is reached. */
    private static final List<String> CHECK_SITES = List.of(
            "SecureXml.scan",
            "PdfSupport.walk",
            "BoundedStreams$Limited.check",
            "BoundedPdfParser.parseObjectDynamically",
            "BoundedPdfParser.loadAllObjectStreams");

    private static String callerOfTheCheck() {
        return StackWalker.getInstance()
                .walk(frames -> frames.map(f -> {
                            String className = f.getClassName();
                            return className.substring(className.lastIndexOf('.') + 1) + "." + f.getMethodName();
                        })
                        .filter(CHECK_SITES::contains)
                        .findFirst()
                        .orElse("?"));
    }

    private static void assertCancelledAt(String site, java.util.function.Consumer<EInvoiceService> call) {
        AtomicInteger reached = new AtomicInteger();
        EInvoiceService.checkObserver = () -> {
            if (site.equals(callerOfTheCheck())) {
                reached.incrementAndGet();
                Thread.currentThread().interrupt();
            }
        };
        try (EInvoiceService service = service(30_000, 1, null, () -> {})) {
            assertThatThrownBy(() -> call.accept(service))
                    .as("a parse cancelled at %s", site)
                    .isInstanceOf(EInvoiceOperationException.class)
                    .hasMessageStartingWith("The parse was cancelled (");
        } finally {
            EInvoiceService.checkObserver = null;
        }
        assertThat(reached.get()).as("the check at %s was reached", site).isPositive();
    }

    /** A one page PDF saved with object streams and a compressed cross reference, and no invoice. */
    private static byte[] compressedBasePdf() {
        try (org.apache.pdfbox.pdmodel.PDDocument document = new org.apache.pdfbox.pdmodel.PDDocument();
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            document.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            document.save(out, org.apache.pdfbox.pdfwriter.compress.CompressParameters.DEFAULT_COMPRESSION);
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theXmlScanChecksForCancellationBetweenEvents() {
        assertCancelledAt("SecureXml.scan", service -> service.parse(XML));
    }

    @Test
    void theEmbeddedFileTreeWalkChecksForCancellationAtEveryNode() {
        assertCancelledAt("PdfSupport.walk", service -> service.parse(PDF));
    }

    @Test
    void everyObjectTheParserLoadsChecksForCancellation() {
        assertCancelledAt("BoundedPdfParser.parseObjectDynamically", service -> service.parse(PDF));
    }

    @Test
    void everyChunkOfADecodedStreamChecksForCancellation() {
        byte[] flateAttachment = TestPdfs.withAttachment("factur-x.xml", XML);
        assertCancelledAt("BoundedStreams$Limited.check", service -> service.parse(flateAttachment));
    }

    @Test
    void everyObjectStreamLoadedForAnEmbeddingChecksForCancellation() {
        byte[] compressedBase = compressedBasePdf();
        assertCancelledAt(
                "BoundedPdfParser.loadAllObjectStreams",
                service -> service.createPdf(Samples.invoice(), compressedBase, Profile.EN16931, "EN", true));
    }

    // ---- the error mapping of a failed parse

    @Test
    void theErrorMappingOfAFailedParse() {
        record Row(Throwable failure, Class<?> expected, String message) {}
        List<Row> rows = List.of(
                new Row(
                        new StackOverflowError(),
                        EInvoiceOperationException.class,
                        "The read of the document ran out of stack (a hostile or oversized document): lower"
                                + " max-document-size or max-concurrent-parses"),
                new Row(
                        new OutOfMemoryError(),
                        EInvoiceOperationException.class,
                        "The read of the document ran out of heap (a hostile or oversized document): lower"
                                + " max-document-size or max-concurrent-parses"),
                new Row(new AssertionError("jvm"), AssertionError.class, "jvm"),
                new Row(new IllegalStateException("as is"), IllegalStateException.class, "as is"));
        for (Row row : rows) {
            Runnable explode = () -> {
                if (row.failure() instanceof Error error) {
                    throw error;
                }
                throw (RuntimeException) row.failure();
            };
            try (EInvoiceService service = service(5_000, 1, null, explode)) {
                var thrown = assertThatThrownBy(() -> service.parse(XML))
                        .isInstanceOf(row.expected())
                        .hasMessage(row.message());
                if (!(row.failure() instanceof StackOverflowError) && !(row.failure() instanceof OutOfMemoryError)) {
                    // rethrown as it is, not wrapped
                    thrown.isSameAs(row.failure());
                }
                assertThat(service.availableParseSlots()).isEqualTo(1);
            }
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
                    .hasMessage("The read of the document took longer than the parse timeout of 50 ms,"
                            + " waiting for a slot included (parse-timeout)");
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
        // close() released permits to wake waiters, and a call after the close gives its own permit back
        int slots = service.availableParseSlots();
        assertThatThrownBy(() -> service.parse(XML)).hasMessage("The E-Invoice service is closed");
        assertThat(service.availableParseSlots()).isEqualTo(slots);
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
    void aHugeTimeoutDoesNotOverflowTheDeadline() {
        for (long timeout : new long[] {Long.MAX_VALUE, Long.MAX_VALUE / 1_000_000 + 1}) {
            try (EInvoiceService service = service(timeout, 1, null, () -> {})) {
                assertThat(service.parse(XML).invoice().number()).isNotBlank();
                assertThat(service.validate(XML).format()).isEqualTo("XML");
            }
        }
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
                .hasMessage("maxConcurrentParses must be between 1 and 1000, got 0");
        assertThatThrownBy(() -> settings(1, -1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("maxConcurrentParses must be between 1 and 1000, got -1");
    }
}
