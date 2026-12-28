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
import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.net.ftp.FTPClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** What a hostile or broken server, or a hostile path, cannot make the connector do. */
class FtpSessionSafetyTest {

    @TempDir
    Path root;

    private FtpTestServer ftp;

    @BeforeEach
    void start() throws Exception {
        ftp = FtpTestServer.plain(root);
    }

    @AfterEach
    void stop() {
        ftp.close();
    }

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    // ---- paths are arguments of a line oriented protocol ----

    @Test
    void aLineBreakInAPathIsRefusedBeforeAnyCommandIsSent() throws Exception {
        Path victim = Files.writeString(root.resolve("data/victim.txt"), "keep me");
        String injected = "/data/x\r\nDELE /data/victim.txt";
        try (FtpServer server = new FtpServer("demo", ftp.config());
                FtpSession s = server.open()) {
            ftp.clearCommands();
            assertThatThrownBy(() -> s.stat(injected)).hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.exists(injected)).hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.get(injected, 10, false)).hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.put(injected, new byte[] {1}, false, true, true))
                    .hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.list(injected, ListOptions.filesIn(1))).hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.move(injected, "/data/y", false, false))
                    .hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.move("/data/y", injected, false, false))
                    .hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.delete(injected, true, true)).hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.mkdir(injected, true)).hasMessageContaining("must not contain");
            assertThatThrownBy(() -> s.stat("/data/a\0b")).hasMessageContaining("must not contain");
            assertThat(ftp.commands()).as("no command reached the server").isEmpty();
        }
        assertThat(victim).exists().hasContent("keep me");
    }

    // ---- input values stay out of messages ----

    @Test
    void noExceptionMessageHoldsAPathOrAFileName() throws Exception {
        String marker = "marker-4711";
        Files.writeString(root.resolve("data/" + marker + "-file"), "x");
        try (FtpServer server = new FtpServer("demo", ftp.config());
                FtpSession s = server.open()) {
            List<Throwable> failures = new java.util.ArrayList<>();
            java.util.function.Consumer<Runnable> run = r -> {
                try {
                    r.run();
                    throw new AssertionError("expected a failure");
                } catch (FtpConnectorException e) {
                    failures.add(e);
                }
            };
            run.accept(() -> s.stat("/data/" + marker + "-missing"));
            run.accept(() -> s.get("/data/" + marker + "-missing", 10, false));
            run.accept(() -> s.get("/data/" + marker + "-file", 0, false));
            run.accept(() -> s.get("/data/" + marker + "-file", 0, true));
            run.accept(() -> s.get("/data/" + marker + "-dir", 10, false));
            run.accept(() -> s.delete("/data/" + marker + "-missing", false, false));
            run.accept(() -> s.list("/data/" + marker + "-missing", ListOptions.filesIn(10)));
            run.accept(() -> s.move("/data/" + marker + "-missing", "/data/" + marker + "-t", false, false));
            run.accept(() -> s.move("/data/" + marker + "-file", "/data/" + marker + "-file", false, false));
            run.accept(() -> s.put("/data/" + marker + "-file", new byte[] {1}, false, true, false));
            run.accept(() -> s.put("/data/" + marker + "-d/" + marker + "-f", new byte[] {1}, false, true, true));
            run.accept(() -> s.mkdir("/data/" + marker + "-file", false));
            assertThat(failures).hasSize(12);
            for (Throwable failure : failures) {
                assertThat(stackTrace(failure)).doesNotContain(marker);
            }
        }
    }

    // ---- the server's words stay out of messages ----

    @Test
    void theTextOfAReplyIsNeverInAnExceptionMessageOrCause() throws Exception {
        try (ScriptedFtpServer scripted = new ScriptedFtpServer("220 SECRET-BANNER\r\n", line -> {
                    String command = line.split(" ")[0].toUpperCase(java.util.Locale.ROOT);
                    return switch (command) {
                        case "USER" -> "331 SECRET-USER\r\n";
                        case "PASS" -> "230 SECRET-LOGIN\r\n";
                        case "TYPE" -> "200 SECRET-TYPE\r\n";
                        case "FEAT" -> "211-Features:\r\n MLST type*;size*;modify*;\r\n211 End\r\n";
                        case "MLST" -> "250-Listing\r\n type=file;size=1;modify=20260101000000; /x\r\n250 End\r\n";
                        case "DELE" -> "550 SECRET-DELE\r\n";
                        case "QUIT" -> "221 SECRET-BYE\r\n";
                        default -> "502 SECRET-UNKNOWN\r\n";
                    };
                });
                FtpServer server = new FtpServer("scripted", plainConfig(scripted.port()));
                FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.delete("/x", false, false))
                    .isInstanceOf(FtpConnectorException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage()).contains("reply 550").doesNotContain("SECRET");
                        assertThat(stackTrace(e)).doesNotContain("SECRET");
                    });
        }
    }

    @Test
    void aMalformedReplyFailsTheConnectionWithoutEchoingIt() throws Exception {
        try (ScriptedFtpServer scripted =
                new ScriptedFtpServer("220 ready\r\n", line -> "SECRET-GARBAGE without a reply code\r\n")) {
            FtpServerConfig config = plainConfig(scripted.port());
            assertThatThrownBy(() -> new FtpServer("scripted", config).open())
                    .isInstanceOf(FtpConnectorException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage()).contains("malformed reply");
                        assertThat(stackTrace(e)).doesNotContain("SECRET");
                    });
        }
    }

    @Test
    void rejectedCredentialsAreNotRetriedAndNeverEchoTheReply() throws Exception {
        try (ScriptedFtpServer scripted = new ScriptedFtpServer("220 ready\r\n", line -> {
            if (line.startsWith("USER")) {
                return "331 password please\r\n";
            }
            return line.startsWith("PASS") ? "530 SECRET-REJECTED\r\n" : "221 bye\r\n";
        })) {
            FtpServerConfig config = plainConfig(scripted.port());
            assertThatThrownBy(() -> new FtpServer("scripted", config).open())
                    .hasMessageContaining("Authentication to FTP server 'scripted'")
                    .hasMessageContaining("reply 530")
                    .satisfies(e -> {
                        assertThat(stackTrace(e)).doesNotContain("SECRET").doesNotContain(FtpTestServer.PASSWORD);
                    });
            assertThat(scripted.received())
                    .as("one attempt")
                    .filteredOn(l -> l.startsWith("PASS"))
                    .hasSize(1);
        }
    }

    // ---- the server cannot redirect the data connection ----

    @Test
    void theDataConnectionGoesToTheControlHostWhateverThePasvReplySays() throws Exception {
        AtomicInteger dataConnections = new AtomicInteger();
        try (ServerSocket data = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread dataThread = new Thread(() -> {
                try (Socket client = data.accept()) {
                    dataConnections.incrementAndGet();
                    client.getOutputStream().write("abc".getBytes(StandardCharsets.US_ASCII));
                } catch (IOException e) {
                    // the test ends the server by closing the socket
                }
            });
            dataThread.setDaemon(true);
            dataThread.start();
            int port = data.getLocalPort();
            // the host application may switch Commons Net's own protection off for the whole JVM
            String property = FTPClient.FTP_IP_ADDRESS_FROM_PASV_RESPONSE;
            String before = System.getProperty(property);
            System.setProperty(property, "true");
            // 203.0.113.9 is documentation address space: a connection to it would hang, not reach the data socket
            String pasv = "227 Entering Passive Mode (203,0,113,9," + (port / 256) + "," + (port % 256) + ")\r\n";
            try (ScriptedFtpServer scripted = new ScriptedFtpServer("220 ready\r\n", line -> {
                        String command = line.split(" ")[0].toUpperCase(java.util.Locale.ROOT);
                        return switch (command) {
                            case "USER" -> "331 x\r\n";
                            case "PASS" -> "230 x\r\n";
                            case "TYPE" -> "200 x\r\n";
                            case "FEAT" -> "211-Features:\r\n MLST type*;size*;modify*;\r\n211 End\r\n";
                            case "MLST" -> "250-Listing\r\n type=file;size=3;modify=20260101000000; /f\r\n250 End\r\n";
                            case "PASV" -> pasv;
                            case "RETR" -> "150 here it comes\r\n226 done\r\n";
                            default -> "221 bye\r\n";
                        };
                    });
                    FtpServer server = new FtpServer("scripted", plainConfig(scripted.port()));
                    FtpSession s = server.open()) {
                assertThat(s.get("/f", 100, false).content()).isEqualTo("abc".getBytes(StandardCharsets.US_ASCII));
            } finally {
                if (before == null) {
                    System.clearProperty(property);
                } else {
                    System.setProperty(property, before);
                }
            }
            assertThat(dataConnections).hasValue(1);
        }
    }

    // ---- bounded listings ----

    @Test
    void aDirectoryAboveTheEntryLimitFailsAndTheSessionIsUnusableAfterwards() throws Exception {
        for (int i = 0; i < 5; i++) {
            Files.writeString(root.resolve("data/f" + i), "x");
        }
        FtpServerConfig config = ftp.config();
        config.setMaxDirectoryEntries(3);
        try (FtpServer server = new FtpServer("demo", config);
                FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.list("/data", ListOptions.filesIn(100)))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("more than 3 entries")
                    .hasMessageContaining("max-directory-entries");
            assertThatThrownBy(() -> s.exists("/data/f0")).hasMessageContaining("open a new session");
        }
        config.setMaxDirectoryEntries(5);
        try (FtpServer server = new FtpServer("demo", config);
                FtpSession s = server.open()) {
            assertThat(s.list("/data", ListOptions.filesIn(100)).entries()).hasSize(5);
        }
    }

    // ---- ERR-9: nothing after a confirmed effect fails the call ----

    @Test
    void aServerThatDropsTheConnectionOnQuitDoesNotFailAConfirmedChange() throws Exception {
        ftp.dropOnQuit(true);
        Logger logger = (Logger) LoggerFactory.getLogger(FtpSession.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try (FtpServer server = new FtpServer("demo", ftp.config())) {
            try (FtpSession s = server.open()) {
                assertThat(s.put("/data/a.txt", "one".getBytes(StandardCharsets.UTF_8), false, true, true)
                                .size())
                        .isEqualTo(3);
            }
            try (FtpSession s = server.open()) {
                s.move("/data/a.txt", "/data/b.txt", false, false);
            }
            try (FtpSession s = server.open()) {
                assertThat(s.mkdir("/data/dir", false)).isTrue();
            }
            try (FtpSession s = server.open()) {
                assertThat(s.delete("/data/b.txt", false, false)).isTrue();
            }
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(root.resolve("data/dir")).isDirectory();
        assertThat(root.resolve("data/a.txt")).doesNotExist();
        assertThat(root.resolve("data/b.txt")).doesNotExist();
        List<ILoggingEvent> warnings =
                appender.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
        assertThat(warnings).hasSize(4);
        assertThat(warnings.get(0).getFormattedMessage())
                .contains("FTP server 'demo'")
                .contains("did not acknowledge the end of the session")
                .contains("the operation itself completed");
    }

    @Test
    void activeModeTransfersWork() {
        FtpServerConfig config = ftp.config();
        config.setPassiveMode(false);
        try (FtpServer server = new FtpServer("demo", config);
                FtpSession s = server.open()) {
            s.put("/data/active.txt", "via PORT".getBytes(StandardCharsets.UTF_8), false, true, true);
            assertThat(new String(s.get("/data/active.txt", 100, false).content(), StandardCharsets.UTF_8))
                    .isEqualTo("via PORT");
            assertThat(s.list("/data", ListOptions.filesIn(10)).entries()).hasSize(1);
        }
    }

    private static FtpServerConfig plainConfig(int port) {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(port);
        config.setUsername("u");
        config.setPassword(FtpTestServer.PASSWORD);
        config.setSecurity(FtpServerConfig.Security.NONE);
        config.setAllowPlainFtp(true);
        config.setConnectTimeout(java.time.Duration.ofSeconds(5));
        config.setOperationTimeout(java.time.Duration.ofSeconds(5));
        return config;
    }
}
