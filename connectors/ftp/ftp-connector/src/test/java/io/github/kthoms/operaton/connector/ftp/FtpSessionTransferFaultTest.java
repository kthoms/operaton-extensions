/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
import io.github.kthoms.operaton.connector.ftp.StubFtpServer.Connection;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * What a data connection that stalls, is reset or is never confirmed does to a session: the failure is loud (a timeout
 * or the reply code), the control connection is in an unknown state afterwards, so the session refuses further
 * commands and sends no more of them, and a transfer that the server did answer with a failure reply leaves the
 * session usable. The server is {@link StubFtpServer}: it plays the faults.
 */
class FtpSessionTransferFaultTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    private static final String FILE_LINE = "-rw-r--r--   1 stub stub        5 Jan 01  2026 f.txt\r\n";

    private static void send(Connection c, byte[] data) throws IOException {
        Socket socket = c.acceptData();
        socket.getOutputStream().write(data);
        socket.getOutputStream().flush();
    }

    /** {@code LIST} answers with one file {@code f.txt}, so that a lookup finds it. */
    private static boolean listing(String command, Connection c) throws IOException {
        if (!command.equals("LIST")) {
            return false;
        }
        c.reply("150 listing");
        try (Socket data = c.acceptData()) {
            data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1));
        }
        c.reply("226 done");
        return true;
    }

    private static void assertRefusesFurtherCommands(StubFtpServer stub, FtpSession session) {
        long lists = stub.count("LIST");
        assertThat(session.isUsable()).isFalse();
        assertThatThrownBy(() -> session.exists("/d/f.txt"))
                .isInstanceOf(FtpConnectorException.class)
                .hasMessageContaining("cannot be used");
        assertThat(stub.count("LIST"))
                .as("no command is sent on an unusable session")
                .isEqualTo(lists);
    }

    @Test
    void aDownloadWhoseDataConnectionStallsTimesOutAndEndsTheSession() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("RETR")) {
                c.reply("150 sending");
                send(c, "ab".getBytes(StandardCharsets.ISO_8859_1));
                c.stall();
                return true;
            }
            return false;
        })) {
            FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open();
            assertThatThrownBy(() -> session.get("/d/f.txt", 100, false))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("timed out");
            assertRefusesFurtherCommands(stub, session);
            session.close();
            assertThat(stub.count("QUIT"))
                    .as("no QUIT on a connection in an unknown state")
                    .isZero();
        }
    }

    @Test
    void aDownloadThatIsNeverConfirmedTimesOutAndEndsTheSession() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("RETR")) {
                c.reply("150 sending");
                try (Socket data = c.acceptData()) {
                    data.getOutputStream().write("hello".getBytes(StandardCharsets.ISO_8859_1));
                }
                // the data is complete, the 226 never comes
                c.stall();
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.get("/d/f.txt", 100, true))
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining("timed out");
                assertThat(stub.count("DELE"))
                        .as("the file is not deleted unconfirmed")
                        .isZero();
                assertRefusesFurtherCommands(stub, session);
            }
        }
    }

    @Test
    void aDownloadAnsweredWithATransferAbortedReplyFailsWithItsCodeAndTheSessionStaysUsable() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("RETR")) {
                c.reply("150 sending");
                try (Socket data = c.acceptData()) {
                    data.getOutputStream().write("hello".getBytes(StandardCharsets.ISO_8859_1));
                }
                c.reply("426 SECRET-CONNECTION-CLOSED");
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.get("/d/f.txt", 100, true))
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining("did not confirm the download as complete (reply 426")
                        .hasMessageNotContaining("SECRET");
                assertThat(stub.count("DELE")).isZero();
                assertThat(session.isUsable()).isTrue();
                assertThat(session.exists("/d/f.txt")).isTrue();
            }
        }
    }

    @Test
    void aDownloadWhoseDataConnectionIsResetFailsAndEndsTheSession() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("RETR")) {
                c.reply("150 sending");
                Socket data = c.acceptData();
                data.getOutputStream().write("ab".getBytes(StandardCharsets.ISO_8859_1));
                data.getOutputStream().flush();
                data.setSoLinger(true, 0); // closing now sends a reset
                data.close();
                c.stall();
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.get("/d/f.txt", 100, false)).isInstanceOf(FtpConnectorException.class);
                assertRefusesFurtherCommands(stub, session);
            }
        }
    }

    @Test
    void anUploadThatIsNeverConfirmedTimesOutAndLeavesNoCleanupCommandOnTheBrokenConnection() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("STOR")) {
                c.reply("150 receiving");
                try (Socket data = c.acceptData()) {
                    data.getInputStream().readAllBytes();
                }
                c.stall();
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.put("/d/new.txt", new byte[] {1, 2, 3}, false, true, true))
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining("timed out");
                assertThat(stub.count("DELE"))
                        .as("the temporary file is not cleaned up on a broken connection")
                        .isZero();
                assertRefusesFurtherCommands(stub, session);
            }
        }
    }

    @Test
    void aListingWhoseDataConnectionStallsTimesOutAndEndsTheSession() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("LIST")) {
                c.reply("150 listing");
                send(c, "-rw-r--r--   1 stub stub".getBytes(StandardCharsets.ISO_8859_1)); // half a line
                c.stall();
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.list("/d", ListOptions.filesIn(10)))
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining("timed out");
                assertThat(session.isUsable()).isFalse();
                assertThatThrownBy(() -> session.list("/d", ListOptions.filesIn(10)))
                        .hasMessageContaining("cannot be used");
            }
        }
    }

    @Test
    void aListingThatIsNeverConfirmedTimesOut() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("LIST")) {
                c.reply("150 listing");
                try (Socket data = c.acceptData()) {
                    data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1));
                }
                c.stall(); // no 226
                return true;
            }
            return false;
        })) {
            try (FtpSession session = new FtpServer("stub", stub.config(TIMEOUT)).open()) {
                assertThatThrownBy(() -> session.list("/d", ListOptions.filesIn(10)))
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining("timed out");
                assertThat(session.isUsable()).isFalse();
            }
        }
    }
}
