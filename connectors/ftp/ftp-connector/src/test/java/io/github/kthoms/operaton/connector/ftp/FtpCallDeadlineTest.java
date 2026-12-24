/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The idle limit (operation-timeout) restarts with every byte; the call deadline (call-timeout) does not. A server
 * that sends one byte well below the idle limit, again and again, must fail the call at the deadline, whether the slow
 * part is a control reply, the login, a download or an upload, plain or over TLS. The trickle outlasts the deadline by
 * far (about 40 s against 3 s), so a failure within the bound can only be the deadline; the idle limit is five times
 * the pause between two bytes.
 */
class FtpCallDeadlineTest {

    private static final Duration OPERATION = Duration.ofSeconds(1);
    private static final Duration CALL = Duration.ofSeconds(3);
    private static final long PAUSE = 200;
    private static final Duration WITHIN = Duration.ofSeconds(15);
    private static final String TRICKLED = "x".repeat(200);
    private static final String FILE_LINE = "-rw-r--r-- 1 u g 400 Jan 01 2026 f.txt\r\n";

    private static final String MESSAGE = "call-timeout of PT3S";

    private static FtpServerConfig config(StubFtpServer stub) {
        FtpServerConfig config = stub.config(OPERATION);
        config.setCallTimeout(CALL);
        return config;
    }

    private static FtpServerConfig tls(int port, FtpServerConfig.Security security, TestCertificates.Pki pki) {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(port);
        config.setUsername("u");
        config.setPassword("p");
        config.setSecurity(security);
        config.setTrustStore(pki.trustStore().toString());
        config.setTrustStorePassword(TestCertificates.PASSWORD);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setOperationTimeout(OPERATION);
        config.setCallTimeout(CALL);
        config.setSystemKey("UNIX");
        config.setMlsd(false);
        return config;
    }

    /** {@code LIST} answers with one file {@code f.txt}, so that a lookup finds it. */
    private static boolean listing(String command, StubFtpServer.Connection c) throws IOException {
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

    private static void assertCut(Duration elapsed) {
        // the deadline, not the end of the trickle (about 40 s) and not an idle timeout (1 s)
        assertThat(elapsed).isGreaterThanOrEqualTo(Duration.ofMillis(2500)).isLessThan(Duration.ofSeconds(10));
    }

    // ---- plain FTP ----

    @Test
    void aControlReplyThatTricklesInFailsAtTheCallTimeout() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("DELE")) {
                c.trickle("250 " + TRICKLED + "\r\n", PAUSE);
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
                            .hasMessageContaining(MESSAGE)
                            .satisfies(e -> assertThat(e.getMessage()).doesNotContain("timed out")));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            assertThat(session.isUsable()).isFalse();
            assertThatThrownBy(() -> session.exists("/d/f.txt"))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("call-timeout");
            long quits = stub.count("QUIT");
            session.close();
            assertThat(stub.count("QUIT"))
                    .as("no QUIT on a connection the deadline closed")
                    .isEqualTo(quits);
        }
    }

    @Test
    void aDownloadThatTricklesInFailsAtTheCallTimeout() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("RETR")) {
                c.reply("150 sending");
                Socket data = c.acceptData();
                for (int i = 0; i < 200; i++) {
                    data.getOutputStream().write('x');
                    data.getOutputStream().flush();
                    Thread.sleep(PAUSE);
                }
                return true;
            }
            return false;
        })) {
            FtpSession session = new FtpServer("stub", config(stub)).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.get("/d/f.txt", 1000, false))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("'stub'")
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            assertThat(session.isUsable()).isFalse();
            session.close();
        }
    }

    @Test
    void anUploadToAServerThatStopsReadingFailsAtTheCallTimeout() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (listing(command, c)) {
                return true;
            }
            if (command.equals("STOR")) {
                c.reply("150 ready");
                c.acceptData();
                c.stall(); // never reads: the client's writes block once the buffers are full
                return true;
            }
            return false;
        })) {
            FtpSession session = new FtpServer("stub", config(stub)).open();
            byte[] content = new byte[96 * 1024 * 1024];
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.put("/d/big.bin", content, false, false, true))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
    }

    @Test
    void aLoginReplyThatTricklesInFailsAtTheCallTimeoutAndIsNotRetried() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("USER")) {
                c.trickle("331 " + TRICKLED + "\r\n", PAUSE);
                return true;
            }
            return false;
        })) {
            FtpServer server = new FtpServer("stub", config(stub));
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(server::open)
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("'stub'")
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            assertThat(stub.count("USER")).as("an expired call is not retried").isEqualTo(1);
        }
    }

    @Test
    void theConnectionAttemptsTogetherStayWithinTheCallTimeout() throws Exception {
        // a server that accepts and never says anything: every attempt waits connect-timeout (1 s); three attempts
        // and their pauses would take about 4.5 s, the call has 3 s
        AtomicInteger accepted = new AtomicInteger();
        List<Socket> held = new CopyOnWriteArrayList<>();
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> {
                try {
                    while (true) {
                        held.add(silent.accept());
                        accepted.incrementAndGet();
                    }
                } catch (IOException e) {
                    // closed by the test
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();
            FtpServerConfig config = new FtpServerConfig();
            config.setHost("127.0.0.1");
            config.setPort(silent.getLocalPort());
            config.setUsername("u");
            config.setPassword("p");
            config.setSecurity(FtpServerConfig.Security.NONE);
            config.setAllowPlainFtp(true);
            config.setConnectTimeout(Duration.ofSeconds(1));
            config.setOperationTimeout(OPERATION);
            config.setCallTimeout(CALL);
            FtpServer server = new FtpServer("silent", config);
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(server::open)
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("the retries share the one deadline")
                    .isLessThan(Duration.ofMillis(4200));
            assertThat(accepted.get()).isLessThanOrEqualTo(3);
        } finally {
            for (Socket socket : held) {
                socket.close();
            }
        }
    }

    @Test
    void closingAnOwnedSessionCancelsTheWatchdogAndSoDoesAFailedOpen() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("PASS")) {
                c.reply("530 no");
                return true;
            }
            return false;
        })) {
            FtpServerConfig config = stub.config(OPERATION);
            config.setCallTimeout(Duration.ofSeconds(30));
            FtpServer server = new FtpServer("stub", config);
            CallDeadline shared = new CallDeadline(Duration.ofSeconds(30));
            assertThatThrownBy(() -> server.open(shared)).isInstanceOf(FtpConnectorException.class);
            assertThat(shared.cancelled())
                    .as("a shared deadline belongs to the caller")
                    .isFalse();
            shared.cancel();
            assertThat(shared.cancelled()).isTrue();
        }
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> false)) {
            FtpSession session = new FtpServer("stub", stub.config(OPERATION)).open();
            CallDeadline deadline = session.deadline();
            assertThat(deadline.cancelled()).isFalse();
            session.close();
            assertThat(deadline.cancelled())
                    .as("closing the session stops its watchdog")
                    .isTrue();
        }
    }

    @Test
    void aSocketReportedAfterTheDeadlineIsClosedAtOnce() throws Exception {
        CallDeadline deadline = new CallDeadline(Duration.ofSeconds(30));
        deadline.expireNowForTest();
        assertThat(deadline.expired()).isTrue();
        try (Socket socket = new Socket()) {
            deadline.track(socket);
            assertThat(socket.isClosed()).isTrue();
        } finally {
            deadline.cancel();
        }
    }

    @Test
    void aDataSocketIsRegisteredBeforeItsTlsHandshake() throws Exception {
        CallDeadline deadline = new CallDeadline(Duration.ofSeconds(30));
        deadline.expireNowForTest();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                ResumingSslSocket socket = new ResumingSslSocket(
                        SSLContext.getDefault().getSocketFactory(), () -> "127.0.0.1", () -> 1, deadline::track)) {
            assertTimeoutPreemptively(
                    Duration.ofSeconds(5),
                    () -> assertThatThrownBy(() -> socket.connect(new java.net.InetSocketAddress(
                                    InetAddress.getLoopbackAddress(), server.getLocalPort())))
                            .as("the raw socket was closed by the expired deadline before the connect and handshake")
                            .isInstanceOf(SocketException.class));
        } finally {
            deadline.cancel();
        }
    }

    // ---- connecting ----

    @Test
    void aSocketFromTheTrackingFactoryIsReportedBeforeItConnects() throws Exception {
        CallDeadline deadline = new CallDeadline(Duration.ofSeconds(30));
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            TrackingSocketFactory factory = new TrackingSocketFactory(deadline, javax.net.SocketFactory.getDefault());
            Socket unconnected = factory.createSocket();
            deadline.expireNowForTest();
            assertTimeoutPreemptively(
                    Duration.ofSeconds(5),
                    () -> assertThatThrownBy(() -> unconnected.connect(new java.net.InetSocketAddress(
                                    InetAddress.getLoopbackAddress(), server.getLocalPort())))
                            .isInstanceOf(SocketException.class));
            assertTimeoutPreemptively(
                    Duration.ofSeconds(5),
                    () -> assertThatThrownBy(
                                    () -> factory.createSocket(InetAddress.getLoopbackAddress(), server.getLocalPort()))
                            .isInstanceOf(SocketException.class));
        } finally {
            deadline.cancel();
        }
    }

    /** A socket whose connect blackholes: it returns only when the socket is closed, as a dropped SYN would. */
    private static final class BlackholeSocket extends Socket {
        private final java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);

        @Override
        public void connect(java.net.SocketAddress endpoint, int timeout) throws IOException {
            try {
                // the connect-timeout (60 s in the test) would be the only other way out
                if (closed.await(timeout, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    throw new SocketException("closed");
                }
                throw new java.net.SocketTimeoutException("connect timed out");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }

        @Override
        public void close() throws IOException {
            closed.countDown();
            super.close();
        }
    }

    @Test
    void aConnectThatHangsIsCutAtTheCallTimeEvenWithALongerConnectTimeout() throws Exception {
        // The control connection and the plain passive data connection are both made by Commons Net as
        // createSocket() + connect(address, connect-timeout) on the factory under test, so this one test covers the
        // shared code path of both; the socket is reported to the deadline before connect is called.
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(21);
        config.setUsername("u");
        config.setPassword("p");
        config.setSecurity(FtpServerConfig.Security.NONE);
        config.setAllowPlainFtp(true);
        config.setConnectTimeout(Duration.ofSeconds(60));
        config.setOperationTimeout(OPERATION);
        config.setCallTimeout(CALL);
        FtpServer server = new FtpServer("hang", config);
        AtomicInteger made = new AtomicInteger();
        server.useSocketFactory(new javax.net.SocketFactory() {
            @Override
            public Socket createSocket() {
                made.incrementAndGet();
                return new BlackholeSocket();
            }

            @Override
            public Socket createSocket(String host, int port) {
                throw new UnsupportedOperationException("not used: Commons Net connects an unconnected socket");
            }

            @Override
            public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
                throw new UnsupportedOperationException("not used");
            }

            @Override
            public Socket createSocket(InetAddress host, int port) {
                throw new UnsupportedOperationException("not used");
            }

            @Override
            public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
                throw new UnsupportedOperationException("not used");
            }
        });
        long start = System.nanoTime();
        assertTimeoutPreemptively(
                WITHIN,
                () -> assertThatThrownBy(server::open)
                        .isInstanceOf(FtpConnectorException.class)
                        .hasMessageContaining(MESSAGE));
        assertCut(Duration.ofNanos(System.nanoTime() - start));
        assertThat(made.get()).as("the expired call is not retried").isEqualTo(1);
    }

    @Test
    void anAcceptedActiveSocketReportsThePortOfTheControlConnection() throws Exception {
        CallDeadline deadline = new CallDeadline(Duration.ofSeconds(30));
        try (ServerSocket listener = new TrackingServerSockets(deadline, raw -> raw, () -> 4711)
                        .createServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
                Socket accepted = listener.accept()) {
            // the JDK finds the TLS session to resume by this port
            assertThat(accepted.getPort()).isEqualTo(4711);
            assertThat(accepted.isConnected()).isTrue();
            client.getOutputStream().write('x');
            assertThat(accepted.getInputStream().read()).isEqualTo('x');
        } finally {
            deadline.cancel();
        }
    }

    // ---- active mode ----

    private static FtpServerConfig active(FtpServerConfig config) {
        config.setPassiveMode(false);
        return config;
    }

    @Test
    void aTransferThatTricklesInOverAnActiveDataConnectionFailsAtTheCallTimeout() throws Exception {
        java.util.concurrent.atomic.AtomicReference<java.net.InetSocketAddress> target =
                new java.util.concurrent.atomic.AtomicReference<>();
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("PORT")) {
                String[] f = argument.split(",");
                target.set(new java.net.InetSocketAddress(
                        f[0] + "." + f[1] + "." + f[2] + "." + f[3],
                        Integer.parseInt(f[4]) * 256 + Integer.parseInt(f[5])));
                c.reply("200 ok");
                return true;
            }
            if (command.equals("LIST") || command.equals("RETR")) {
                c.reply("150 sending");
                try (Socket data =
                        new Socket(target.get().getAddress(), target.get().getPort())) {
                    if (command.equals("LIST")) {
                        data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1));
                    } else {
                        for (int i = 0; i < 200; i++) {
                            data.getOutputStream().write('x');
                            data.getOutputStream().flush();
                            Thread.sleep(PAUSE);
                        }
                    }
                }
                if (command.equals("LIST")) {
                    c.reply("226 done");
                }
                return true;
            }
            return false;
        })) {
            FtpSession session = new FtpServer("stub", active(config(stub))).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.get("/d/f.txt", 1000, false))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
    }

    @Test
    void aServerThatNeverConnectsBackFailsWithinTheCallTimeout() throws Exception {
        try (StubFtpServer stub = new StubFtpServer(false, (command, argument, c) -> {
            if (command.equals("PORT")) {
                // about 2 s of trickle (below the 2 s idle limit between two bytes), so that the wait for the
                // connection starts with about 1 s of the call left and the idle limit (2 s) is the later of the two
                c.trickle("200 ok-xxxx\r\n", 170);
                return true;
            }
            if (command.equals("LIST")) {
                c.reply("150 listing");
                c.stall();
                return true;
            }
            return false;
        })) {
            FtpServerConfig config = active(stub.config(Duration.ofSeconds(2)));
            config.setCallTimeout(CALL);
            FtpSession session = new FtpServer("stub", config).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.exists("/d/f.txt"))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
    }

    @Test
    void theListeningSocketOfAnActiveDataConnectionIsClosedByTheDeadline() throws Exception {
        CallDeadline deadline = new CallDeadline(Duration.ofMillis(500));
        java.net.ServerSocket listener =
                new TrackingServerSockets(deadline).createServerSocket(0, 1, InetAddress.getLoopbackAddress());
        // no accept timeout: only the deadline can end the wait
        assertTimeoutPreemptively(
                Duration.ofSeconds(5),
                () -> assertThatThrownBy(listener::accept).isInstanceOf(SocketException.class));
        assertThat(listener.isClosed()).isTrue();
    }

    @Test
    void aSocketAcceptedOnTheListeningSocketIsReportedToTheDeadline() throws Exception {
        CallDeadline deadline = new CallDeadline(Duration.ofSeconds(30));
        try (java.net.ServerSocket listener =
                        new TrackingServerSockets(deadline).createServerSocket(0, 1, InetAddress.getLoopbackAddress());
                Socket client = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort())) {
            Socket accepted = listener.accept();
            deadline.expireNowForTest();
            assertThat(accepted.isClosed()).isTrue();
            assertThat(client.isClosed()).isFalse();
        } finally {
            deadline.cancel();
        }
    }

    // ---- FTPS ----

    private void tlsControlAndData(FtpServerConfig.Security security, Path directory) throws Exception {
        TestCertificates.Pki pki =
                TestCertificates.create(directory, "deadline", "localhost", "dns:localhost,ip:127.0.0.1");
        boolean implicit = security == FtpServerConfig.Security.IMPLICIT_TLS;
        // a control reply that trickles in, after a normal login
        try (TlsScriptedFtpServer server = TlsScriptedFtpServer.full(
                pki.keyStore(),
                implicit,
                line -> line.startsWith("DELE") ? TlsScriptedFtpServer.TRICKLE + "250 " + TRICKLED + "\r\n" : null,
                (command, data) -> data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1)))) {
            FtpSession session = new FtpServer("tls", tls(server.port(), security, pki)).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.delete("/d/f.txt", false, false))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining("'tls'")
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
        // a listing that trickles in over the TLS data connection
        try (TlsScriptedFtpServer server =
                TlsScriptedFtpServer.full(pki.keyStore(), implicit, line -> null, (command, data) -> {
                    for (int i = 0; i < 200; i++) {
                        data.getOutputStream().write('x');
                        data.getOutputStream().flush();
                        Thread.sleep(PAUSE);
                    }
                })) {
            FtpSession session = new FtpServer("tls", tls(server.port(), security, pki)).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.list("/d", FtpSession.ListOptions.filesIn(10)))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
        // an upload to a server that stops reading
        try (TlsScriptedFtpServer server =
                TlsScriptedFtpServer.full(pki.keyStore(), implicit, line -> null, (command, data) -> {
                    if (command.equals("LIST")) {
                        data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1));
                    } else {
                        Thread.sleep(60_000);
                    }
                })) {
            FtpSession session = new FtpServer("tls", tls(server.port(), security, pki)).open();
            byte[] content = new byte[96 * 1024 * 1024];
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.put("/d/big.bin", content, false, false, true))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
    }

    @Test
    void theDeadlineHoldsOverAnActiveTlsDataConnection(@TempDir Path directory) throws Exception {
        TestCertificates.Pki pki =
                TestCertificates.create(directory, "deadline", "localhost", "dns:localhost,ip:127.0.0.1");
        try (TlsScriptedFtpServer server =
                TlsScriptedFtpServer.full(pki.keyStore(), false, line -> null, (command, data) -> {
                    for (int i = 0; i < 200; i++) {
                        data.getOutputStream().write('x');
                        data.getOutputStream().flush();
                        Thread.sleep(PAUSE);
                    }
                })) {
            FtpSession session =
                    new FtpServer("tls", active(tls(server.port(), FtpServerConfig.Security.EXPLICIT_TLS, pki))).open();
            long start = System.nanoTime();
            assertTimeoutPreemptively(
                    WITHIN,
                    () -> assertThatThrownBy(() -> session.list("/d", FtpSession.ListOptions.filesIn(10)))
                            .isInstanceOf(FtpConnectorException.class)
                            .hasMessageContaining(MESSAGE));
            assertCut(Duration.ofNanos(System.nanoTime() - start));
            session.close();
        }
    }

    @Test
    void theDeadlineHoldsOnExplicitFtps(@TempDir Path directory) throws Exception {
        tlsControlAndData(FtpServerConfig.Security.EXPLICIT_TLS, directory);
    }

    @Test
    void theDeadlineHoldsOnImplicitFtps(@TempDir Path directory) throws Exception {
        tlsControlAndData(FtpServerConfig.Security.IMPLICIT_TLS, directory);
    }

    @Test
    void aStuckTlsConnectionNeverBlocksTheDeadlineOfAnotherCall(@TempDir Path directory) throws Exception {
        TestCertificates.Pki pki =
                TestCertificates.create(directory, "deadline", "localhost", "dns:localhost,ip:127.0.0.1");
        // the server never sends a TLS close_notify and never finishes its reply: the TLS layer of the client could
        // not be closed gracefully, the raw sockets are
        try (TlsScriptedFtpServer server = TlsScriptedFtpServer.full(
                pki.keyStore(),
                false,
                line -> line.startsWith("DELE") ? TlsScriptedFtpServer.TRICKLE + "250 " + TRICKLED + "\r\n" : null,
                (command, data) -> data.getOutputStream().write(FILE_LINE.getBytes(StandardCharsets.ISO_8859_1)))) {
            FtpServer ftp = new FtpServer("tls", tls(server.port(), FtpServerConfig.Security.EXPLICIT_TLS, pki));
            FtpSession first = ftp.open();
            FtpSession second = ftp.open();
            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                long start = System.nanoTime();
                Future<?> one = executor.submit(() -> first.delete("/d/f.txt", false, false));
                Future<?> two = executor.submit(() -> second.delete("/d/f.txt", false, false));
                assertTimeoutPreemptively(WITHIN, () -> {
                    assertThatThrownBy(one::get).hasRootCauseInstanceOf(FtpConnectorException.class);
                    assertThatThrownBy(two::get).hasRootCauseInstanceOf(FtpConnectorException.class);
                });
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(8));
            } finally {
                executor.shutdownNow();
                first.close();
                second.close();
            }
        }
    }
}
