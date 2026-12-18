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
        try (TikaService service = service(300, 1)) {
            long start = System.nanoTime();
            assertThatThrownBy(() -> service.extractText(doc("sleeps"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("The text extraction of 'document' took longer than the parse timeout of 300 ms"
                            + " (parse-timeout)");
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .isBetween(Duration.ofMillis(250), Duration.ofSeconds(5));
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilTrue(Behaviours.STOPPED_BY_CANCEL);
        }
    }

    @Test
    void theTimeoutAppliesToEveryOperationAndTheSlotIsFreedWhenTheParseEnds() {
        try (TikaService service = service(300, 1)) {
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
        try (TikaService service = service(300, 1)) {
            assertThatThrownBy(() -> service.extractMetadata(doc("spins"), null, null))
                    .hasMessageContaining("took longer than the parse timeout of 300 ms");
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(() -> assertThat(service.extractText(doc("fine"), null, null, null, false)
                                    .text())
                            .isEqualTo("fine"));
        }
    }

    @Test
    void whenEveryParseSlotIsHeldByAParseThatIgnoresTheCancellationTheNextCallFailsAtOnce() {
        try (TikaService service = service(300, 1)) {
            assertThatThrownBy(() -> service.extractText(doc("ignores-interrupts"), null, null, null, false))
                    .hasMessageContaining("took longer than the parse timeout of 300 ms");

            assertThatThrownBy(() -> service.extractText(doc("fine"), null, null, null, false))
                    .isInstanceOf(TikaOperationException.class)
                    .hasMessage("No parse slot became free within the parse timeout of 300 ms: 1 parses are running"
                            + " (max-concurrent-parses)");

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
        TikaService service = service(300, 1);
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
