/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.collectionEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.fileEntry;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.multistatus;
import static io.github.kthoms.operaton.connector.webdav.StubWebdavServer.respond;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.webdav.WebdavSession.ListOptions;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * What the connector does with answers a real server does not give on request: redirects, oversized
 * and stalled bodies, hostile XML, hostile text in answers, confirmations it cannot read. The stub
 * speaks real HTTP on a loopback port; the failure messages must never carry what the stub sent.
 */
class WebdavHostileServerTest {

    private static final String HOSTILE = "SECRET-FROM-THE-SERVER-9f3a";

    private static ListOptions all() {
        return new ListOptions(e -> true, 1, EnumSet.allOf(WebdavResults.EntryType.class), 100);
    }

    @Test
    void aRedirectWithinTheSameOriginIsFollowedWithTheSameMethodAndTheCredentials() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    if (exchange.getRequestURI().getPath().equals("/dav/a.txt")) {
                        exchange.getResponseHeaders().add("Location", "/dav/moved/a.txt");
                        respond(exchange, 307, null, "");
                    } else {
                        respond(exchange, 200, "text/plain", "found");
                    }
                });
                WebdavServer server = stub.open("stub")) {
            assertThat(server.open().get("/a.txt", 100, false).content())
                    .isEqualTo("found".getBytes(StandardCharsets.UTF_8));

            assertThat(stub.requests())
                    .extracting(StubWebdavServer.Request::path)
                    .containsExactly("/dav/a.txt", "/dav/moved/a.txt");
            assertThat(stub.requests().get(1).headers().getFirst("Authorization"))
                    .startsWith("Basic ");
        }
    }

    @Test
    void aRedirectToAnotherHostOrPortIsRefusedAndTheCredentialsAreNotSentThere() {
        try (StubWebdavServer other = new StubWebdavServer(exchange -> respond(exchange, 200, "text/plain", "leak"));
                StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + other.port() + "/" + HOSTILE);
                    respond(exchange, 302, null, "");
                });
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().get("/a.txt", 100, false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("redirected to another scheme, host or port")
                    .hasMessageNotContaining(HOSTILE)
                    .extracting(e -> ((WebdavConnectorException) e).getStatusCode())
                    .isEqualTo(302);

            assertThat(other.requests())
                    .as("nothing was sent to the other origin")
                    .isEmpty();
        }
    }

    @Test
    void redirectsAreBoundedByMaxRedirects() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.equals("/dav/final")) {
                respond(exchange, 200, "text/plain", "ok");
                return;
            }
            int hop = path.equals("/dav/a.txt") ? 1 : Integer.parseInt(path.substring("/dav/hop".length())) + 1;
            exchange.getResponseHeaders().add("Location", hop == 3 ? "/dav/final" : "/dav/hop" + hop);
            respond(exchange, 301, null, "");
        })) {
            WebdavServerConfig atCap = stub.config();
            atCap.setMaxRedirects(3);
            WebdavServerConfig overCap = stub.config();
            overCap.setMaxRedirects(2);
            try (WebdavServer ok = new WebdavServer("ok", atCap);
                    WebdavServer bad = new WebdavServer("bad", overCap)) {
                assertThat(ok.open().get("/a.txt", 100, false).content()).hasSize(2);
                assertThatThrownBy(() -> bad.open().get("/a.txt", 100, false))
                        .isInstanceOf(WebdavConnectorException.class)
                        .hasMessageContaining("too many redirects");
            }
        }
    }

    @Test
    void aRedirectWithoutAUsableLocationFails() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> respond(exchange, 301, null, ""));
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().get("/a.txt", 100, false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("without a usable Location");
        }
    }

    @Test
    void aBodyOverTheLimitFailsWhetherItIsDeclaredOrStreamed() {
        try (StubWebdavServer declared =
                        new StubWebdavServer(exchange -> respond(exchange, 200, "text/plain", "x".repeat(11)));
                StubWebdavServer streamed = new StubWebdavServer(exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    try (OutputStream out = exchange.getResponseBody()) {
                        for (int i = 0; i < 20; i++) {
                            out.write("xxxxx".getBytes(StandardCharsets.UTF_8));
                            out.flush();
                        }
                    } catch (IOException e) {
                        // the client cancelled the transfer at the limit, which is what is being tested
                        assertThat(e).isInstanceOf(IOException.class);
                    }
                });
                StubWebdavServer exact =
                        new StubWebdavServer(exchange -> respond(exchange, 200, "text/plain", "x".repeat(10)));
                WebdavServer a = declared.open("a");
                WebdavServer b = streamed.open("b");
                WebdavServer c = exact.open("c")) {
            assertThatThrownBy(() -> a.open().get("/f", 10, false)).isInstanceOf(WebdavFileTooLargeException.class);
            assertThatThrownBy(() -> b.open().get("/f", 10, false)).isInstanceOf(WebdavFileTooLargeException.class);
            assertThat(c.open().get("/f", 10, false).content()).hasSize(10);
        }
    }

    @Test
    void aStalledBodyFailsWithinTheRequestTimeoutInsteadOfHanging() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
            exchange.sendResponseHeaders(200, 100);
            OutputStream out = exchange.getResponseBody();
            out.write("partial".getBytes(StandardCharsets.UTF_8));
            out.flush();
            try {
                Thread.sleep(8000); // the stalled server: the client must give up first
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        })) {
            WebdavServerConfig config = stub.config();
            config.setRequestTimeout(Duration.ofSeconds(1));
            try (WebdavServer server = new WebdavServer("stub", config)) {
                long start = System.nanoTime();

                assertThatThrownBy(() -> server.open().get("/slow.bin", 1000, false))
                        .isInstanceOf(WebdavConnectorException.class)
                        .hasMessageContaining("no complete answer within request-timeout");

                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            }
        }
    }

    @Test
    void maxCallDurationBoundsTheWholeOperationAcrossRedirects() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.getResponseHeaders().add("Location", "/dav/next");
            respond(exchange, 301, null, "");
        })) {
            WebdavServerConfig config = stub.config();
            config.setRequestTimeout(Duration.ofSeconds(1));
            config.setMaxCallDuration(Duration.ofSeconds(1));
            config.setMaxRedirects(10);
            try (WebdavServer server = new WebdavServer("stub", config)) {
                assertThatThrownBy(() -> server.open().get("/a", 100, false))
                        .isInstanceOf(WebdavConnectorException.class)
                        .hasMessageMatching(".*(exceeded max-call-duration|no complete answer within).*");
                assertThat(stub.requests().size()).isLessThan(10);
            }
        }
    }

    @Test
    void textInAFailureAnswerNeverReachesTheMessageOrItsCauses() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    exchange.getResponseHeaders().add("X-Detail", HOSTILE);
                    respond(exchange, 500, "text/plain", "internal error " + HOSTILE);
                });
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().put("/a.txt", new byte[] {1}, false, true))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("HTTP 500")
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(String.valueOf(t.getMessage())).doesNotContain(HOSTILE);
                        }
                    });
        }
    }

    @Test
    void aConfirmedUploadWhoseETagCannotBeReadCompletesAndLeavesTheETagUnset() {
        Logger logger = (Logger) LoggerFactory.getLogger(WebdavSession.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        Level before = logger.getLevel();
        logger.setLevel(Level.WARN);
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    exchange.getResponseHeaders().add("ETag", "\"" + "e".repeat(300) + HOSTILE + "\"");
                    respond(exchange, 201, null, "");
                });
                WebdavServer server = stub.open("stub")) {
            WebdavResults.PutResult result = server.open().put("/a.txt", new byte[] {1, 2}, false, true);

            assertThat(result.created()).isTrue();
            assertThat(result.size()).isEqualTo(2);
            assertThat(result.etag()).as("an unreadable ETag is left unset").isNull();
            assertThat(stub.requests()).as("one PUT: nothing is retried").hasSize(1);
            assertThat(appender.list)
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .singleElement()
                    .satisfies(event -> {
                        assertThat(event.getFormattedMessage()).contains("ETag header cannot be read");
                        assertThat(event.getFormattedMessage()).doesNotContain(HOSTILE);
                    });
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
    }

    @Test
    void aConfirmationWithAnUnexpectedSuccessStatusLeavesCreatedUnset() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> respond(exchange, 202, null, ""));
                WebdavServer server = stub.open("stub")) {
            WebdavResults.PutResult result = server.open().put("/a.txt", new byte[] {1}, false, true);

            assertThat(result.created()).isNull();
            assertThat(result.etag()).isNull();
        }
    }

    @Test
    void aMultiStatusAnswerToADeleteIsNotAConfirmation() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> {
                    if (exchange.getRequestMethod().equals("PROPFIND")) {
                        multistatus(exchange, collectionEntry("/dav/dir/"));
                    } else {
                        multistatus(
                                exchange,
                                "<d:response><d:href>/dav/dir/locked.txt</d:href><d:status>HTTP/1.1 423 Locked</d:status>"
                                        + "</d:response>");
                    }
                });
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().delete("/dir", true, false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("HTTP 207 (multi-status");
        }
    }

    @Test
    void aMultiStatusAnswerToAMoveFailsTheCall() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> multistatus(exchange, ""));
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().move("/a", "/b", false, false))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("could not move every resource");
        }
    }

    @Test
    void aListingWithADoctypeAndAnExternalEntityIsRefusedAndNothingIsFetched() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> respond(
                        exchange,
                        207,
                        "application/xml",
                        "<?xml version=\"1.0\"?><!DOCTYPE m [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
                                + "<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>/dav/&xxe;</d:href></d:response>"
                                + "</d:multistatus>"));
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().list("/dir", all()))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("DOCTYPE")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("root:"));
        }
    }

    @Test
    void aListingNestedAtTheDepthLimitPassesAndOneLevelDeeperFails() {
        // levels: multistatus 1, response 2, propstat 3, prop 4, then the extra nesting inside a dead property
        try (StubWebdavServer atLimit =
                        new StubWebdavServer(exchange -> multistatus(exchange, deepResponse("/dav/dir/", 8)));
                StubWebdavServer tooDeep =
                        new StubWebdavServer(exchange -> multistatus(exchange, deepResponse("/dav/dir/", 9)))) {
            WebdavServerConfig config = atLimit.config();
            config.setMaxXmlDepth(8);
            WebdavServerConfig config2 = tooDeep.config();
            config2.setMaxXmlDepth(8);
            try (WebdavServer ok = new WebdavServer("ok", config);
                    WebdavServer bad = new WebdavServer("bad", config2)) {
                assertThat(ok.open().list("/dir", all()).entries()).isEmpty();
                assertThatThrownBy(() -> bad.open().list("/dir", all()))
                        .isInstanceOf(WebdavConnectorException.class)
                        .hasMessageContaining("nested deeper than max-xml-depth (8)");
            }
        }
    }

    /** A collection entry whose dead property nests so that the document is {@code depth} levels deep. */
    private static String deepResponse(String href, int depth) {
        // multistatus(1) response(2) propstat(3) prop(4) x(5)...
        StringBuilder open = new StringBuilder();
        StringBuilder close = new StringBuilder();
        for (int level = 5; level <= depth; level++) {
            open.append("<x:n xmlns:x=\"urn:x\">");
            close.insert(0, "</x:n>");
        }
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop><d:resourcetype><d:collection/>"
                + "</d:resourcetype>" + open + close + "</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>"
                + "</d:response>";
    }

    @Test
    void aListingAnswerAtTheSizeLimitPassesAndOneByteOverFails() {
        String head = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\">"
                + collectionEntry("/dav/dir/");
        String tail = "</d:multistatus>";
        int pad = 1024 - head.length() - tail.length();
        String exactly = head + " ".repeat(pad) + tail;
        try (StubWebdavServer atCap =
                        new StubWebdavServer(exchange -> respond(exchange, 207, "application/xml", exactly));
                StubWebdavServer overCap =
                        new StubWebdavServer(exchange -> respond(exchange, 207, "application/xml", exactly + " "))) {
            WebdavServerConfig c1 = atCap.config();
            c1.setMaxResponseBytes(1024);
            WebdavServerConfig c2 = overCap.config();
            c2.setMaxResponseBytes(1024);
            try (WebdavServer ok = new WebdavServer("ok", c1);
                    WebdavServer bad = new WebdavServer("bad", c2)) {
                assertThat(exactly.getBytes(StandardCharsets.UTF_8)).hasSize(1024);
                assertThat(ok.open().list("/dir", all()).entries()).isEmpty();
                assertThatThrownBy(() -> bad.open().list("/dir", all()))
                        .isInstanceOf(WebdavFileTooLargeException.class);
            }
        }
    }

    @Test
    void anEntryOutsideTheBaseUrlOrOnAnotherHostFailsTheListing() {
        try (StubWebdavServer outside = new StubWebdavServer(
                        exchange -> multistatus(exchange, collectionEntry("/dav/dir/") + fileEntry("/etc/passwd", 1)));
                StubWebdavServer otherHost = new StubWebdavServer(exchange -> multistatus(
                        exchange, collectionEntry("/dav/dir/") + fileEntry("http://127.0.0.2/dav/dir/x", 1)));
                StubWebdavServer traversal = new StubWebdavServer(exchange ->
                        multistatus(exchange, collectionEntry("/dav/dir/") + fileEntry("/dav/dir/../../x", 1)));
                WebdavServer a = outside.open("a");
                WebdavServer b = otherHost.open("b");
                WebdavServer c = traversal.open("c")) {
            assertThatThrownBy(() -> a.open().list("/dir", all())).hasMessageContaining("outside the base URL");
            assertThatThrownBy(() -> b.open().list("/dir", all())).hasMessageContaining("another host");
            assertThatThrownBy(() -> c.open().list("/dir", all())).hasMessageContaining("unusable path");
        }
    }

    @Test
    void aMalformedSizeOrDateInAListingFailsLoudly() {
        try (StubWebdavServer badSize = new StubWebdavServer(
                        exchange -> multistatus(
                                exchange,
                                collectionEntry("/dav/dir/")
                                        + "<d:response><d:href>/dav/dir/x</d:href><d:propstat><d:prop><d:getcontentlength>12abc"
                                        + "</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"));
                StubWebdavServer badDate = new StubWebdavServer(
                        exchange -> multistatus(
                                exchange,
                                collectionEntry("/dav/dir/")
                                        + "<d:response><d:href>/dav/dir/x</d:href><d:propstat><d:prop><d:getlastmodified>yesterday"
                                        + "</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"));
                WebdavServer a = badSize.open("a");
                WebdavServer b = badDate.open("b")) {
            assertThatThrownBy(() -> a.open().list("/dir", all())).hasMessageContaining("size that is no number");
            assertThatThrownBy(() -> b.open().list("/dir", all())).hasMessageContaining("no RFC 1123 date");
        }
    }

    @Test
    void anAnswerThatIsNotXmlFailsWithoutQuotingIt() {
        try (StubWebdavServer stub = new StubWebdavServer(
                        exchange -> respond(exchange, 207, "application/xml", "<oops " + HOSTILE));
                WebdavServer server = stub.open("stub")) {
            assertThatThrownBy(() -> server.open().list("/dir", all()))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("not well-formed XML")
                    .satisfies(e -> {
                        for (Throwable t = e; t != null; t = t.getCause()) {
                            assertThat(String.valueOf(t.getMessage())).doesNotContain(HOSTILE);
                        }
                    });
        }
    }

    @Test
    void plainHttpToALoopbackIpLiteralNeedsNoOptIn() {
        try (StubWebdavServer stub = new StubWebdavServer(exchange -> respond(exchange, 200, "text/plain", "ok"));
                WebdavServer server = stub.open("stub")) {
            assertThat(server.open().get("/a", 100, false).content()).hasSize(2);
            assertThat(stub.requests().get(0).headers().getFirst("Authorization"))
                    .startsWith("Basic ");
        }
    }
}
