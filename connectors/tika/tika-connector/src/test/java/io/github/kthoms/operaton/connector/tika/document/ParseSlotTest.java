/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.tika.Fixtures;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.mime.MediaType;
import org.apache.tika.parser.AbstractParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.XHTMLContentHandler;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;

/**
 * The parse slots (max-concurrent-parses): a slot is given back exactly once on every path, N concurrent callers never
 * run more parses than there are slots, and what a parser throws that is an {@link Error} is reported, never swallowed.
 */
class ParseSlotTest {

    private static final String MARKER = "SENSITIVE-MARKER-9f3a";

    /** What the document's text says the parser does. */
    static final class Scripted extends AbstractParser {
        private static final long serialVersionUID = 1L;

        static final AtomicInteger IN_FLIGHT = new AtomicInteger();
        static final AtomicInteger MAX_IN_FLIGHT = new AtomicInteger();

        /** Counts down when a parse starts, so a test can wait until {@code n} parses run at the same time. */
        static volatile CountDownLatch together = new CountDownLatch(0);

        @Override
        public Set<MediaType> getSupportedTypes(ParseContext context) {
            return Set.of(MediaType.TEXT_PLAIN);
        }

        @Override
        public void parse(InputStream stream, ContentHandler handler, Metadata metadata, ParseContext context)
                throws IOException, SAXException, TikaException {
            String mode = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            switch (mode) {
                case "out-of-memory" -> throw new OutOfMemoryError(MARKER);
                case "stack-overflow" -> throw new StackOverflowError(MARKER);
                case "linkage-error" -> throw new LinkageError(MARKER);
                case "assertion-error" -> throw new AssertionError(MARKER);
                case "counted" -> {
                    int now = IN_FLIGHT.incrementAndGet();
                    MAX_IN_FLIGHT.accumulateAndGet(now, Math::max);
                    try {
                        together.countDown();
                        try {
                            // holds the parse until the expected number of parses run together (or gives up waiting)
                            together.await(5, TimeUnit.SECONDS);
                            // a short overlap window for any parse that should not be running yet
                            Thread.sleep(20);
                        } catch (InterruptedException e) {
                            throw new TikaException("interrupted", e);
                        }
                    } finally {
                        IN_FLIGHT.decrementAndGet();
                    }
                }
                default -> {}
            }
            XHTMLContentHandler xhtml = new XHTMLContentHandler(handler, metadata);
            xhtml.startDocument();
            xhtml.element("p", mode);
            xhtml.endDocument();
        }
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

    private static TikaService service(long timeoutMillis, int concurrent, ExecutorService executor) {
        TikaService.Settings settings = TestSupport.settings(1024, 1000, timeoutMillis, concurrent, 500, 1000);
        return executor == null
                ? new TikaService(settings, new Scripted(), (stream, metadata) -> MediaType.TEXT_PLAIN)
                : new TikaService(settings, new Scripted(), (stream, metadata) -> MediaType.TEXT_PLAIN, executor);
    }

    private static byte[] doc(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    // ---- the slot is given back when the call gives up before its task started

    @Test
    void aCallThatTimesOutBeforeItsTaskStartedGivesItsSlotBackAndTheTaskNeverRunsLater() {
        HeldExecutor executor = new HeldExecutor();
        try (TikaService service = service(50, 2, executor)) {
            assertThatThrownBy(() -> service.extractText(doc("fine"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("The text extraction of 'document' took longer than the parse timeout of 50 ms"
                            + " (parse-timeout)");
            assertThat(executor.heldCount()).isEqualTo(1);
            assertThat(service.availableParseSlots()).isEqualTo(2);

            // the pool thread finally gets to the cancelled task: it must neither parse nor release a second time
            executor.runHeld();

            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    @Test
    void everySlotComesBackWhenManyCallsTimeOutBeforeTheirTasksStart() {
        HeldExecutor executor = new HeldExecutor();
        try (TikaService service = service(30, 3, executor)) {
            for (int i = 0; i < 10; i++) {
                assertThatThrownBy(() -> service.extractMetadata(doc("fine"), null, null))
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
        try (TikaService service = service(30_000, 2, executor)) {
            Thread caller = new Thread(() -> {
                try {
                    service.extractText(doc("fine"), null, null, null, false);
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
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("The text extraction was interrupted");
            assertThat(interruptFlagKept).isTrue();
            assertThat(service.availableParseSlots()).isEqualTo(2);
            executor.runHeld();
            assertThat(service.availableParseSlots()).isEqualTo(2);
        }
    }

    // ---- Errors of the parser

    @Test
    void anOutOfMemoryErrorOfTheParserFailsTheCallWithTheErrorAsItsCauseAndGivesTheSlotBack() {
        try (TikaService service = service(2000, 1, null)) {
            assertThatThrownBy(() -> service.extractText(doc("out-of-memory"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("ran out of heap")
                    .hasMessageContaining("max-unpacked-size")
                    .hasMessageNotContaining(MARKER)
                    .satisfies(e -> {
                        assertThat(e.getCause())
                                .isInstanceOf(TikaOperationException.LibraryFailure.class)
                                .hasMessage("java.lang.OutOfMemoryError");
                        assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER);
                    });
            assertSlotsFree(service, 1);
        }
    }

    @Test
    void aStackOverflowErrorOfTheParserFailsTheCallAndGivesTheSlotBack() {
        try (TikaService service = service(2000, 1, null)) {
            assertThatThrownBy(() -> service.extractMetadata(doc("stack-overflow"), null, null))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessageContaining("nested too deeply")
                    .satisfies(e -> {
                        assertThat(e.getCause()).hasMessage("java.lang.StackOverflowError");
                        assertThat(TestSupport.stackTrace(e)).doesNotContain(MARKER);
                    });
            assertSlotsFree(service, 1);
        }
    }

    @Test
    void anyOtherErrorIsRethrownAsItIsAndTheSlotComesBack() {
        try (TikaService service = service(2000, 1, null)) {
            assertThatThrownBy(() -> service.extractText(doc("linkage-error"), null, null, null, false))
                    .isInstanceOf(LinkageError.class)
                    .hasMessage(MARKER);
            assertThatThrownBy(() -> service.detectLanguage(doc("assertion-error"), null, null))
                    .isInstanceOf(AssertionError.class)
                    .hasMessage(MARKER);
            assertSlotsFree(service, 1);
        }
    }

    private static void assertSlotsFree(TikaService service, int expected) {
        // the slot is released when the parse thread ends, which is just after the caller was told
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(service.availableParseSlots()).isEqualTo(expected));
    }

    // ---- N concurrent callers never exceed the bound

    @Test
    void manyConcurrentCallersNeverRunMoreParsesThanThereAreSlotsAndAllOfThemFinish() throws Exception {
        int slots = 2;
        int callers = 8;
        Scripted.IN_FLIGHT.set(0);
        Scripted.MAX_IN_FLIGHT.set(0);
        Scripted.together = new CountDownLatch(slots);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try (TikaService service = service(30_000, slots, null)) {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> service.extractText(doc("counted"), null, null, null, false)
                        .text()));
            }
            for (Future<String> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo("counted");
            }

            // the slots were all in use at once (the parses waited for each other), and never more than that
            assertThat(Scripted.together.getCount()).isZero();
            assertThat(Scripted.MAX_IN_FLIGHT.get()).isEqualTo(slots);
            assertSlotsFree(service, slots);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void realFormatsAreParsedCorrectlyByManyThreadsAtOnce() throws Exception {
        byte[] docx = Fixtures.docx("Invoice 4711", "Alice", "2026-03-04T05:06:07Z", "Hello Tika");
        byte[] eml = Fixtures.eml("Invoice 4712", "Please pay");
        byte[] html = Fixtures.html("Page", "Carol", "d", "<p>Body text</p>");
        int callers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try (TikaService service = new TikaService(TikaService.Settings.defaults())) {
            List<Future<List<String>>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> {
                    List<String> seen = new ArrayList<>();
                    for (int round = 0; round < 5; round++) {
                        seen.add(service.extractText(docx, null, null, null, false)
                                .text());
                        seen.add(String.valueOf(service.extractMetadata(eml, null, null)
                                .metadata()
                                .get("dc:title")));
                        seen.add(service.extractText(html, null, null, null, false)
                                .text());
                        seen.add(service.detectLanguage(
                                        "The quick brown fox jumps over the lazy dog and runs through the forest.")
                                .language());
                    }
                    return seen;
                }));
            }
            for (Future<List<String>> result : results) {
                List<String> seen = result.get(60, TimeUnit.SECONDS);
                for (int i = 0; i < seen.size(); i += 4) {
                    assertThat(seen.subList(i, i + 4)).containsExactly("Hello Tika", "Invoice 4712", "Body text", "en");
                }
            }
            assertThat(service.availableParseSlots()).isEqualTo(TikaService.Settings.DEFAULT_MAX_CONCURRENT_PARSES);
        } finally {
            pool.shutdownNow();
        }
    }
}
