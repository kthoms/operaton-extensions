/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.ftp.FtpResults.Entry;
import io.github.kthoms.operaton.connector.ftp.FtpResults.EntryType;
import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
import io.github.kthoms.operaton.connector.ftp.StubFtpServer.Connection;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/**
 * What a server that lists links, nests directories without end, puts control characters into names or words its
 * failures in its own text cannot make the connector do. The server is {@link StubFtpServer}: it plays the listings.
 */
class FtpSessionHostileServerTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    private static void data(Connection c, String text) throws IOException {
        c.reply("150 data");
        try (Socket socket = c.acceptData()) {
            socket.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
        }
        c.reply("226 done");
    }

    /** An MLSD server: {@code mlsd} gives the listing of a path, every path is a directory. */
    private static StubFtpServer mlsdServer(Function<String, String> mlsd) throws IOException {
        return new StubFtpServer(true, (command, argument, c) -> {
            switch (command) {
                case "MLST" ->
                    c.reply("250-Listing\r\n type=dir;size=0;modify=20260101000000; " + argument + "\r\n250 End");
                case "MLSD" -> data(c, mlsd.apply(argument));
                case "RMD", "DELE" -> c.reply("250 done");
                default -> {
                    return false;
                }
            }
            return true;
        });
    }

    // ---- recursive delete ----

    @Test
    void aRecursiveDeleteStopsAtTheDepthOfAListing() throws Exception {
        try (StubFtpServer stub = mlsdServer(path -> "type=dir;size=0;modify=20260101000000; d\r\n")) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.delete("/root", true, false))
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining("nested deeper than 64 levels");
            }
            assertThat(stub.count("MLSD"))
                    .as("one listing per level up to the limit")
                    .isEqualTo(64);
            assertThat(stub.count("RMD"))
                    .as("nothing is removed when the limit is hit")
                    .isZero();
        }
    }

    @Test
    void aRecursiveDeleteNeverEntersALinkTheServerReportsAsAnythingButADirectory() throws Exception {
        String root = "type=file;size=1;modify=20260101000000; a\r\n"
                + "type=OS.unix=slink:/etc;size=4;modify=20260101000000; link\r\n"
                + "type=dir-link;size=0;modify=20260101000000; dirlink\r\n"
                + "type=OS.unix=symlink:/var;size=0;modify=20260101000000; sym\r\n"
                + "type=dir;size=0;modify=20260101000000; real\r\n";
        try (StubFtpServer stub = mlsdServer(path -> path.equals("/root") ? root : "")) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                // what the listing makes of such entries: OS.unix=slink and OS.unix=symlink are symbolic links, any
                // other
                // type (dir-link) is of the kind 'other'; none is a file or a directory
                assertThat(session.list("/root", new ListOptions(e -> true, 1, EnumSet.allOf(EntryType.class), 10))
                                .entries())
                        .filteredOn(e -> List.of("link", "dirlink", "sym").contains(e.name()))
                        .extracting(Entry::name, Entry::type)
                        .containsExactlyInAnyOrder(
                                org.assertj.core.groups.Tuple.tuple("link", EntryType.SYMLINK),
                                org.assertj.core.groups.Tuple.tuple("sym", EntryType.SYMLINK),
                                org.assertj.core.groups.Tuple.tuple("dirlink", EntryType.OTHER));
                assertThat(session.delete("/root", true, false)).isTrue();
            }
            assertThat(stub.received())
                    .contains(
                            "DELE /root/a",
                            "DELE /root/link",
                            "DELE /root/dirlink",
                            "DELE /root/sym",
                            "RMD /root/real",
                            "RMD /root")
                    .doesNotContain("MLSD /root/link", "MLSD /root/dirlink", "MLSD /root/sym");
        }
    }

    @Test
    void aRecursiveDeleteNeverEntersASymbolicLinkOfAListCommand() throws Exception {
        String slash = "drwxr-xr-x   2 stub stub        0 Jan 01  2026 root\r\n";
        String root = "-rw-r--r--   1 stub stub        1 Jan 01  2026 a\r\n"
                + "lrwxrwxrwx   1 stub stub        4 Jan 01  2026 link -> /etc\r\n"
                + "drwxr-xr-x   2 stub stub        0 Jan 01  2026 real\r\n";
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            switch (command) {
                case "LIST" -> data(c, argument.equals("/") ? slash : argument.equals("/root") ? root : "");
                case "RMD", "DELE" -> c.reply("250 done");
                default -> {
                    return false;
                }
            }
            return true;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThat(session.list("/root", ListOptions.filesIn(10)).entries())
                        .extracting(Entry::name)
                        .containsExactly("a");
                assertThat(session.list("/root", new ListOptions(e -> true, 1, EnumSet.of(EntryType.SYMLINK), 10))
                                .entries())
                        .extracting(Entry::name)
                        .containsExactly("link");
                assertThat(session.delete("/root", true, false)).isTrue();
            }
            assertThat(stub.received())
                    .contains("DELE /root/a", "DELE /root/link", "RMD /root/real", "RMD /root")
                    .doesNotContain("LIST /root/link");
        }
    }

    // ---- names with control characters ----

    @Test
    void aListedNameWithAControlCharacterIsIgnoredAndLogged() throws Exception {
        String listing = "type=file;size=1;modify=20260101000000; ok.csv\r\n"
                + "type=file;size=1;modify=20260101000000; esc\u001b[31mred.csv\r\n"
                + "type=file;size=1;modify=20260101000000; tab\there.csv\r\n"
                + "type=file;size=1;modify=20260101000000; del\u007f.csv\r\n"
                + "type=file;size=1;modify=20260101000000; c1\u0085.csv\r\n"
                + "type=file;size=1;modify=20260101000000; Bestellung M\u00e4rz.csv\r\n";
        Logger logger = (Logger) LoggerFactory.getLogger(FtpSession.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try (StubFtpServer stub = mlsdServer(path -> listing);
                FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
            assertThat(session.list("/d", ListOptions.filesIn(10)).entries())
                    .extracting(Entry::name)
                    .containsExactly("Bestellung M\u00e4rz.csv", "ok.csv");
        } finally {
            logger.detachAppender(logs);
        }
        assertThat(logs.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .hasSize(4)
                .allSatisfy(event -> assertThat(event.getFormattedMessage())
                        .contains("control character")
                        .doesNotContain("esc")
                        .doesNotContain("tab"));
    }

    // ---- the server's words stay out of the cause chain ----

    @Test
    void aRefusedAuthTlsKeepsTheReplyCodeAndNotTheReplyTextInTheCauseChain() throws Exception {
        try (ScriptedFtpServer scripted = new ScriptedFtpServer(
                "220 ready\r\n",
                line -> line.startsWith("AUTH") ? "534 SECRET-AUTH-REFUSED\r\n" : "502 SECRET-OTHER\r\n")) {
            FtpServerConfig config = new FtpServerConfig();
            config.setHost("127.0.0.1");
            config.setPort(scripted.port());
            config.setUsername("u");
            config.setPassword("p");
            config.setConnectTimeout(Duration.ofSeconds(5));
            config.setOperationTimeout(Duration.ofSeconds(5));
            FtpServer server = new FtpServer("scripted", config);
            assertThatThrownBy(server::open).isInstanceOf(FtpTlsException.class).satisfies(e -> {
                assertThat(e.getMessage()).contains("reply 534").doesNotContain("SECRET");
                assertThat(stackTrace(e)).doesNotContain("SECRET");
                assertThat(e.getCause())
                        .as("a cause is chained: where it happened")
                        .isNotNull();
            });
        }
    }

    @Test
    void aSystemTypeFailureKeepsTheReplyCodeAndNotTheReplyTextInTheCauseChain() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            switch (command) {
                case "LIST" -> data(c, "");
                case "SYST" -> c.reply("500 SECRET-SYST-TEXT");
                default -> {
                    return false;
                }
            }
            return true;
        })) {
            FtpServerConfig config = stub.config(TIMEOUT);
            config.setSystemKey(null); // the connector must ask the server
            try (FtpSession session = new FtpServer("stub", config).open()) {
                assertThatThrownBy(() -> session.list("/d", ListOptions.filesIn(10)))
                        .isInstanceOf(FtpConnectorException.class)
                        .satisfies(e -> {
                            assertThat(e.getMessage()).contains("reply 500").doesNotContain("SECRET");
                            assertThat(stackTrace(e)).doesNotContain("SECRET");
                        });
            }
        }
    }

    @Test
    void aTransportFailureChainsACauseWithTheKindAndTheStackButNotTheMessage() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("LIST")) {
                c.reply("150 listing");
                Socket data = c.acceptData();
                data.getOutputStream().write("-rw-r--r--   1 stu".getBytes(StandardCharsets.ISO_8859_1));
                data.getOutputStream().flush();
                data.setSoLinger(true, 0);
                data.close();
                c.stall();
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(Duration.ofSeconds(2))).open()) {
                assertThatThrownBy(() -> session.list("/d", ListOptions.filesIn(10)))
                        .isInstanceOf(FtpConnectorException.class)
                        .satisfies(e -> {
                            Throwable cause = e.getCause();
                            assertThat(cause).isNotNull();
                            assertThat(cause.getMessage()).startsWith("java.");
                            assertThat(cause.getMessage()).doesNotContain(" ");
                            assertThat(cause.getStackTrace()).isNotEmpty();
                        });
            }
        }
    }

    // ---- the reply code of a missing path is the one the server sent ----

    @Test
    void aMissingDirectoryReportsTheReplyCodeTheServerSent() throws Exception {
        for (String code : List.of("450", "550")) {
            try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
                if (command.equals("LIST")) {
                    c.reply(code + " SECRET-NOT-THERE");
                    return true;
                }
                return false;
            })) {
                try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                    assertThatThrownBy(() -> session.list("/missing", ListOptions.filesIn(10)))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("no such file or directory (reply " + code + ")")
                            .hasMessageNotContaining("SECRET");
                }
            }
        }
    }

    private static FtpServerConfig plain(int port) {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(port);
        config.setUsername("u");
        config.setPassword("p");
        config.setSecurity(FtpServerConfig.Security.NONE);
        config.setAllowPlainFtp(true);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setOperationTimeout(Duration.ofSeconds(5));
        return config;
    }

    private static FtpServerConfig tls(int port, FtpServerConfig.Security security, TestCertificates.Pki pki) {
        FtpServerConfig config = plain(port);
        config.setAllowPlainFtp(false);
        config.setSecurity(security);
        config.setTrustStore(pki.trustStore().toString());
        config.setTrustStorePassword(TestCertificates.PASSWORD);
        return config;
    }

    private static void assertBounded(FtpServer server, String limit) {
        assertThatThrownBy(server::open)
                .isInstanceOf(FtpConnectorException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage())
                            .contains("'scripted'")
                            .contains(limit)
                            .doesNotContain("SECRET");
                    assertThat(stackTrace(e)).doesNotContain("SECRET");
                });
    }

    private static final String ENDLESS_LINE = "SECRET".repeat(1024 * 1024 / 6);

    @Test
    void aReplyLineWithoutALineEndIsBoundedAndNeverEchoed() throws Exception {
        try (ScriptedFtpServer scripted = new ScriptedFtpServer("220 " + ENDLESS_LINE, line -> "500 no\r\n")) {
            assertBounded(new FtpServer("scripted", plain(scripted.port())), "more than 8192 characters");
        }
    }

    @Test
    void aReplyThatNeverEndsInContinuationLinesIsBoundedAndNeverEchoed() throws Exception {
        try (ScriptedFtpServer scripted = new ScriptedFtpServer(
                "220 ready\r\n",
                line -> line.startsWith("USER") ? "331-SECRET more\r\n".repeat(50_000) : "500 no\r\n")) {
            assertBounded(new FtpServer("scripted", plain(scripted.port())), "more than 1000 lines");
        }
    }

    @Test
    void aBareLineFeedStreamAndNumberOnlyContinuationsAreBounded() throws Exception {
        try (ScriptedFtpServer scripted = new ScriptedFtpServer("220 SECRET\n".repeat(100_000), line -> "500 no\r\n")) {
            assertBounded(new FtpServer("scripted", plain(scripted.port())), "more than 8192 characters");
        }
        try (ScriptedFtpServer scripted =
                new ScriptedFtpServer("220-SECRET\r\n" + "220\r\n".repeat(100_000), line -> "500 no\r\n")) {
            assertBounded(new FtpServer("scripted", plain(scripted.port())), "more than 1000 lines");
        }
    }

    @Test
    void theBoundAlsoHoldsAfterAuthTlsOnExplicitFtps(@TempDir Path directory) throws Exception {
        TestCertificates.Pki pki =
                TestCertificates.create(directory, "hostile", "localhost", "dns:localhost,ip:127.0.0.1");
        // the reply to PBSZ, the first command after the control connection was secured, has no line end
        try (TlsScriptedFtpServer scripted =
                new TlsScriptedFtpServer(pki.keyStore(), false, "220 ready\r\n", line -> "200 " + ENDLESS_LINE)) {
            assertBounded(
                    new FtpServer("scripted", tls(scripted.port(), FtpServerConfig.Security.EXPLICIT_TLS, pki)),
                    "more than 8192 characters");
        }
        // and a reply that never ends, to a command after the TLS setup
        try (TlsScriptedFtpServer scripted = new TlsScriptedFtpServer(
                pki.keyStore(),
                false,
                "220 ready\r\n",
                line -> line.startsWith("USER") ? "331-SECRET more\r\n".repeat(50_000) : "200 ok\r\n")) {
            assertBounded(
                    new FtpServer("scripted", tls(scripted.port(), FtpServerConfig.Security.EXPLICIT_TLS, pki)),
                    "more than 1000 lines");
        }
    }

    @Test
    void theBoundHoldsOnImplicitFtps(@TempDir Path directory) throws Exception {
        TestCertificates.Pki pki =
                TestCertificates.create(directory, "hostile", "localhost", "dns:localhost,ip:127.0.0.1");
        try (TlsScriptedFtpServer scripted =
                new TlsScriptedFtpServer(pki.keyStore(), true, "220 " + ENDLESS_LINE, line -> "500 no\r\n")) {
            assertBounded(
                    new FtpServer("scripted", tls(scripted.port(), FtpServerConfig.Security.IMPLICIT_TLS, pki)),
                    "more than 8192 characters");
        }
        try (TlsScriptedFtpServer scripted = new TlsScriptedFtpServer(
                pki.keyStore(),
                true,
                "220 ready\r\n",
                line -> line.startsWith("USER") ? "331-SECRET more\r\n".repeat(50_000) : "200 ok\r\n")) {
            assertBounded(
                    new FtpServer("scripted", tls(scripted.port(), FtpServerConfig.Security.IMPLICIT_TLS, pki)),
                    "more than 1000 lines");
        }
    }
}
