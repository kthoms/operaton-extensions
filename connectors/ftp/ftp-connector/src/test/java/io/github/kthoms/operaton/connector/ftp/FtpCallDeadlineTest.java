/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * The idle limit (operation-timeout) restarts with every byte; the call deadline (call-timeout) does not. A server
 * that sends one byte just below the idle limit, again and again, must fail the call within the deadline, whether
 * the slow part is a control reply, the login or a download.
 */
class FtpCallDeadlineTest {

    private static final Duration OPERATION = Duration.ofMillis(300);
    private static final Duration CALL = Duration.ofMillis(1500);
    private static final long PAUSE = 200;
    private static final Duration WITHIN = Duration.ofSeconds(8);

    private static final String FILE_LINE = "-rw-r--r-- 1 u g 400 Jan 01 2026 f.txt\r\n";

    /** {@code LIST} answers with one file {@code f.txt}, so that a lookup finds it. */
    private static boolean listing(String command, StubFtpServer.Connection c) throws java.io.IOException {
        if (!command.equals("LIST")) {
            return false;
        }
        c.reply("150 listing");
        try (java.net.Socket data = c.acceptData()) {
            data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1));
        }
        c.reply("226 done");
        return true;
    }

    private static FtpServerConfig config(StubFtpServer stub) {
        FtpServerConfig config = stub.config(OPERATION);
        config.setCallTimeout(CALL);
        return config;
    }

    @Test
    void aControlReplyThatTricklesInFailsWithinTheCallTimeout() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("DELE")) {
                c.trickle("250 " + "x".repeat(200) + "\r\n", PAUSE);
                return true;
            }
            return false;
        })) {
            FtpSession session = new FtpServer("stub", config(stub)).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.delete("/d/f.txt", false, false))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("'stub'")
                            .hasMessageContaining("call-timeout of PT1.5S")
                            .satisfies(e -> assertThat(e.getMessage()).doesNotContain("timed out")));
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(session.isUsable()).isFalse();
            assertThatThrownBy(() -> session.exists("/d/f.txt"))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("call-timeout");
            session.close();
        }
    }

    @Test
    void aDownloadThatTricklesInFailsWithinTheCallTimeout() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("RETR")) {
                c.reply("150 sending");
                var data = c.acceptData();
                for (int i = 0; i < 400; i++) {
                    data.getOutputStream().write('x');
                    data.getOutputStream().flush();
                    Thread.sleep(PAUSE);
                }
                return true;
            }
            return false;
        })) {
            FtpSession session = new FtpServer("stub", config(stub)).open();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.get("/d/f.txt", 1000, false))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("'stub'")
                            .hasMessageContaining("call-timeout of PT1.5S"));
            assertThat(session.isUsable()).isFalse();
            session.close();
        }
    }

    @Test
    void aLoginReplyThatTricklesInFailsWithinTheCallTimeoutAndIsNotRetried() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("USER")) {
                c.trickle("331 " + "x".repeat(200) + "\r\n", PAUSE);
                return true;
            }
            return false;
        })) {
            FtpServer server = new FtpServer("stub", config(stub));
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(server::open)
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("'stub'")
                            .hasMessageContaining("call-timeout of PT1.5S"));
            assertThat(stub.count("USER")).as("an expired call is not retried").isEqualTo(1);
        }
    }

    @Test
    void aSessionThatIsClosedInTimeIsNotTouchedByTheDeadlineLater() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> false)) {
            FtpServerConfig config = stub.config(OPERATION);
            config.setCallTimeout(Duration.ofMillis(500));
            FtpServer server = new FtpServer("stub", config);
            FtpSession session = server.open();
            assertThat(session.isUsable()).isTrue();
            session.close();
            long quits = stub.count("QUIT");
            // closing cancelled the watchdog: nothing fires after the deadline would have passed
            Thread.sleep(700);
            assertThat(quits).isEqualTo(1);
            try (FtpSession next = server.open()) {
                assertThat(next.isUsable()).isTrue();
            }
        }
    }
}
