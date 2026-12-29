/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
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

/** The parse timeout, the bound on concurrent parses and the lifecycle, with parser doubles that block on purpose. */
class ConcurrencyTest {

    /** A parser whose behaviour is chosen by the document's text. */
    static final class Behaviours extends AbstractParser {
        private static final long serialVersionUID = 1L;

        static final CountDownLatch RELEASE = new CountDownLatch(1);
        static final AtomicBoolean STOPPED_BY_CANCEL = new AtomicBoolean();

        @Override
        public Set<MediaType> getSupportedTypes(ParseContext context) {
            return Set.of(MediaType.TEXT_PLAIN);
        }

        @Override
        public void parse(InputStream stream, ContentHandler handler, Metadata metadata, ParseContext context)
                throws IOException, SAXException, TikaException {
            String mode = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            XHTMLContentHandler xhtml = new XHTMLContentHandler(handler, metadata);
            xhtml.startDocument();
            switch (mode) {
                case "sleeps" -> {
                    try {
                        // a deliberate delay inside a test double: the parse is cancelled by the timeout long before
                        Thread.sleep(60_000);
                    } catch (InterruptedException e) {
                        STOPPED_BY_CANCEL.set(true);
                        throw new TikaException("interrupted", e);
                    }
                }
                case "spins" -> {
                    // emits elements until the handler stops the parse: a parser that never checks for interrupts
                    while (true) {
                        xhtml.startElement("b");
                        xhtml.endElement("b");
                    }
                }
                case "spins-text" -> {
                    // emits whitespace until the handler stops the parse (no element, so only characters() checks)
                    while (true) {
                        xhtml.characters(" ");
                        // one character per millisecond keeps the output below Tika's zip bomb ratio guard
                        long next = System.nanoTime() + 1_000_000;
                        while (System.nanoTime() < next) {
                            Thread.onSpinWait();
                        }
                    }
                }
                case "ignores-interrupts" -> {
                    boolean interrupted = false;
                    while (true) {
                        try {
                            RELEASE.await();
                            break;
                        } catch (InterruptedException e) {
                            interrupted = true;
                        }
                    }
                    if (interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }
                default -> xhtml.element("p", mode);
            }
            xhtml.endDocument();
        }
    }

    private static TikaService service(long timeoutMillis, int concurrent) {
        return new TikaService(
                TestSupport.settings(1024, 1000, timeoutMillis, concurrent, 500, 1000),
                new Behaviours(),
                (stream, metadata) -> MediaType.TEXT_PLAIN);
    }

    private static byte[] doc(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void aParseThatOutlastsTheTimeoutFailsAndIsCancelled() {
        try (TikaService service = service(1000, 1)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> service.extractText(doc("sleeps"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage(
                            "The text extraction of 'document' took longer than the parse timeout of 1000 ms, waiting for a slot"
                                    + " included (parse-timeout)");
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isBetween(Duration.ofMillis(950), Duration.ofSeconds(5));
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilTrue(Behaviours.STOPPED_BY_CANCEL);
        }
    }

    @Test
    void theTimeoutAppliesToEveryOperationAndTheSlotIsFreedWhenTheParseEnds() {
        try (TikaService service = service(1000, 1)) {
            assertThatThrownBy(() -> service.extractMetadata(doc("sleeps"), null, null))
                    .hasMessageContaining("The metadata extraction of 'document' took longer than the parse timeout");
            assertThatThrownBy(() -> service.detectLanguage(doc("sleeps"), null, null))
                    .hasMessageContaining("The language detection of 'document' took longer than the parse timeout");
            // the cancelled parses end, their slots are free again: a normal document is read
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(service.extractText(doc("fine"), null, null, null, false)
                                    .text())
                            .isEqualTo("fine"));
        }
    }

    @Test
    void aParseThatNeverChecksForInterruptsIsStoppedByTheHandlerWhenTheTimeoutCancelsIt() {
        try (TikaService service = service(1000, 1)) {
            assertThatThrownBy(() -> service.extractMetadata(doc("spins"), null, null))
                    .hasMessageContaining("took longer than the parse timeout of 1000 ms");
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(service.extractText(doc("fine"), null, null, null, false)
                                    .text())
                            .isEqualTo("fine"));
        }
    }

    /** Each cooperative check of the handlers on its own: without it the parse spins on and keeps its slot. */
    @Test
    void theCharactersCheckOfTheDiscardHandlerStopsAParseThatOnlyEmitsText() {
        try (TikaService service = service(1000, 1)) {
            assertThatThrownBy(() -> service.extractMetadata(doc("spins-text"), null, null))
                    .hasMessageContaining("took longer than the parse timeout of 1000 ms");
            assertSlotFreeAgain(service);
        }
    }

    @Test
    void theCharactersCheckOfTheTextCollectorStopsAParseThatOnlyEmitsText() {
        try (TikaService service = service(1000, 1)) {
            assertThatThrownBy(() -> service.extractText(doc("spins-text"), null, null, null, false))
                    .hasMessageContaining("took longer than the parse timeout of 1000 ms");
            assertSlotFreeAgain(service);
        }
    }

    @Test
    void theElementCheckStopsAParseThatOnlyEmitsElementsAndFreesItsSlot() {
        try (TikaService service = service(1000, 1)) {
            assertThatThrownBy(() -> service.extractText(doc("spins"), null, null, null, false))
                    .hasMessageContaining("took longer than the parse timeout of 1000 ms");
            assertSlotFreeAgain(service);
        }
    }

    private static void assertSlotFreeAgain(TikaService service) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(service.availableParseSlots()).isEqualTo(1));
    }

    /** Holds the only slot for 60 percent of the timeout: the wait and the parse share one deadline. */
    static final class HoldingParser extends AbstractParser {
        private static final long serialVersionUID = 1L;
        final CountDownLatch hold = new CountDownLatch(1);

        @Override
        public Set<MediaType> getSupportedTypes(ParseContext context) {
            return Set.of(MediaType.TEXT_PLAIN);
        }

        @Override
        public void parse(InputStream stream, ContentHandler handler, Metadata metadata, ParseContext context)
                throws IOException, SAXException, TikaException {
            String mode = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            try {
                if (mode.equals("hold")) {
                    hold.await(30, java.util.concurrent.TimeUnit.SECONDS);
                } else {
                    // the probe: blocks until the timeout cancels it
                    Thread.sleep(60_000);
                }
            } catch (InterruptedException e) {
                throw new TikaException("interrupted", e);
            }
        }
    }

    @Test
    void theSlotWaitAndTheParseShareOneDeadline() throws Exception {
        long timeout = 2000;
        long held = 1200;
        HoldingParser parser = new HoldingParser();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.ScheduledExecutorService timer =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
        try (TikaService service = new TikaService(
                TestSupport.settings(1024, 1000, timeout, 1, 500, 1000),
                parser,
                (stream, metadata) -> MediaType.TEXT_PLAIN)) {
            pool.submit(() -> service.extractText(doc("hold"), null, null, null, false));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(service.availableParseSlots()).isZero());
            timer.schedule(parser.hold::countDown, held, java.util.concurrent.TimeUnit.MILLISECONDS);

            long start = System.nanoTime();
            assertThatThrownBy(() -> service.extractText(doc("probe"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("The text extraction of 'document' took longer than the parse timeout of 2000 ms,"
                            + " waiting for a slot included (parse-timeout)");
            // one deadline fails at about T; a split clock (wait, then a full timeout) would fail at H + T
            long elapsed = Duration.ofNanos(System.nanoTime() - start).toMillis();
            assertThat(elapsed).isBetween(timeout - 100, timeout + held / 2);
        } finally {
            parser.hold.countDown();
            pool.shutdownNow();
            timer.shutdownNow();
        }
    }

    @Test
    void closeWakesACallerThatWaitsForASlotAtOnce() throws Exception {
        HoldingParser parser = new HoldingParser();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        TikaService service = new TikaService(
                TestSupport.settings(1024, 1000, 30_000, 1, 500, 1000),
                parser,
                (stream, metadata) -> MediaType.TEXT_PLAIN);
        try {
            pool.submit(() -> service.extractText(doc("hold"), null, null, null, false));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(service.availableParseSlots()).isZero());
            java.util.concurrent.Future<?> waiter =
                    pool.submit(() -> service.extractText(doc("probe"), null, null, null, false));
            // the waiter is blocked in the slot wait: nothing can finish it but close()
            Thread.sleep(300);
            assertThat(waiter.isDone()).isFalse();
            long start = System.nanoTime();
            service.close();
            assertThatThrownBy(() -> waiter.get(5, java.util.concurrent.TimeUnit.SECONDS))
                    .hasRootCauseMessage("The Tika service is closed");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        } finally {
            parser.hold.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void whenEveryParseSlotIsHeldByAParseThatIgnoresTheCancellationTheNextCallFailsAtOnce() {
        try (TikaService service = service(1000, 1)) {
            assertThatThrownBy(() -> service.extractText(doc("ignores-interrupts"), null, null, null, false))
                    .hasMessageContaining("took longer than the parse timeout of 1000 ms");

            assertThatThrownBy(() -> service.extractText(doc("fine"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage(
                            "No parse slot became free within 1000 ms: 1 parses are running (max-concurrent-parses)");

            Behaviours.RELEASE.countDown();
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(service.extractText(doc("fine"), null, null, null, false)
                                    .text())
                            .isEqualTo("fine"));
        }
    }

    @Test
    void aClosedServiceRefusesNewParsesAndCloseIsIdempotent() {
        TikaService service = service(1000, 1);
        assertThat(service.extractText(doc("fine"), null, null, null, false).text())
                .isEqualTo("fine");

        service.close();
        service.close();

        assertThatThrownBy(() -> service.extractText(doc("fine"), null, null, null, false))
                .isInstanceOf(TikaOperationException.class)
                .hasMessage("The Tika service is closed");
        // the refused call gave its slot back
        assertThatThrownBy(() -> service.extractText(doc("fine"), null, null, null, false))
                .hasMessage("The Tika service is closed");
    }

    @Test
    void parsesRunOnDaemonThreadsOfTheirOwn() {
        try (TikaService service = service(1000, 2)) {
            assertThat(service.extractText(doc("fine"), null, null, null, false).text())
                    .isEqualTo("fine");
        }
        assertThat(Thread.getAllStackTraces().keySet())
                .noneMatch(t -> t.getName().startsWith("tika-parse-") && !t.isDaemon());
    }
}
