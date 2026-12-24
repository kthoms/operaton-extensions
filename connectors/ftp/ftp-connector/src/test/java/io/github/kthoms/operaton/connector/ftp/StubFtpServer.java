/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

/**
 * A server that speaks the FTP protocol on a control connection and, in passive mode, on data connections, and lets
 * the test script what happens to each command: a stand-in for the faults that a real server only shows by accident
 * (a data connection that stalls or is reset, a transfer that is never confirmed, a listing that nests forever). It
 * is a stub of the protocol, not a file server: the replies and the data of a listing are what the test says. The
 * real boundary is covered by {@link FtpTestServer} (Apache MINA FtpServer) and by the container tests.
 *
 * <p>Without a script the server accepts any login, answers {@code TYPE}, {@code FEAT}, {@code PASV} and {@code QUIT},
 * and refuses everything else with 502.
 */
final class StubFtpServer implements AutoCloseable {

    /** Handles the commands the test is interested in; returns {@code false} for those it leaves to the default. */
    @FunctionalInterface
    interface Script {
        boolean handle(String command, String argument, Connection connection) throws IOException, InterruptedException;
    }

    /** One client connection as the script sees it. */
    final class Connection {
        private final OutputStream out;
        private ServerSocket passive;

        Connection(OutputStream out) {
            this.out = out;
        }

        /** Sends a reply line (the line end is added). */
        void reply(String line) throws IOException {
            out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }

        /** Sends {@code text} one byte at a time with a pause after each: a server that never quite goes idle. */
        void trickle(String text, long pauseMillis) throws IOException, InterruptedException {
            for (byte b : text.getBytes(StandardCharsets.ISO_8859_1)) {
                out.write(b);
                out.flush();
                Thread.sleep(pauseMillis);
            }
        }

        /** Waits for the client's data connection of the last {@code PASV}. */
        Socket acceptData() throws IOException {
            if (passive == null) {
                throw new IllegalStateException("no PASV before a transfer command");
            }
            return passive.accept();
        }

        /** Blocks until the stub is closed: a server that has gone quiet. */
        void stall() throws InterruptedException {
            closed.await();
        }

        private void openPassive() throws IOException {
            closePassive();
            passive = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            int port = passive.getLocalPort();
            reply("227 Entering Passive Mode (127,0,0,1," + (port >> 8) + "," + (port & 0xff) + ")");
        }

        private void closePassive() {
            if (passive != null) {
                try {
                    passive.close();
                } catch (IOException e) {
                    // the connection ends anyway
                }
            }
        }
    }

    private final ServerSocket socket;
    private final List<String> received = new CopyOnWriteArrayList<>();
    private final CountDownLatch closed = new CountDownLatch(1);
    private final boolean mlst;
    private final Script script;

    /**
     * @param mlst whether {@code FEAT} advertises {@code MLST}, so that the connector reads metadata with {@code
     *     MLSD}/{@code MLST}; without it the connector uses {@code LIST}
     */
    StubFtpServer(boolean mlst, Script script) throws IOException {
        this.mlst = mlst;
        this.script = script;
        socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread acceptor = new Thread(this::accept, "stub-ftp-server");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    /** Every command line received, as sent. */
    List<String> received() {
        return List.copyOf(received);
    }

    /** How many received commands have this name (upper case). */
    long count(String command) {
        return received.stream()
                .filter(line -> line.toUpperCase(java.util.Locale.ROOT).startsWith(command + " ")
                        || line.equalsIgnoreCase(command))
                .count();
    }

    /** A plain FTP configuration for the stub, listing mode {@code LIST} with unix style lines. */
    FtpServerConfig config(java.time.Duration operationTimeout) {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("127.0.0.1");
        config.setPort(port());
        config.setUsername("stub");
        config.setPassword("stub-pw");
        config.setSecurity(FtpServerConfig.Security.NONE);
        config.setAllowPlainFtp(true);
        config.setConnectTimeout(java.time.Duration.ofSeconds(10));
        config.setOperationTimeout(operationTimeout);
        config.setSystemKey("UNIX");
        config.setMlsd(mlst);
        return config;
    }

    private void accept() {
        while (!socket.isClosed()) {
            try {
                Socket client = socket.accept();
                Thread thread = new Thread(() -> serve(client), "stub-ftp-connection");
                thread.setDaemon(true);
                thread.start();
            } catch (IOException e) {
                // closed by the test
            }
        }
    }

    private void serve(Socket client) {
        try (client) {
            Connection connection = new Connection(client.getOutputStream());
            connection.reply("220 stub ready");
            BufferedReader in =
                    new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
            String line;
            while ((line = in.readLine()) != null) {
                received.add(line);
                int space = line.indexOf(' ');
                String command = (space < 0 ? line : line.substring(0, space)).toUpperCase(java.util.Locale.ROOT);
                String argument = space < 0 ? "" : line.substring(space + 1);
                if (script.handle(command, argument, connection)) {
                    continue;
                }
                switch (command) {
                    case "USER" -> connection.reply("331 password please");
                    case "PASS" -> connection.reply("230 logged in");
                    case "TYPE" -> connection.reply("200 type set");
                    case "FEAT" ->
                        connection.reply(
                                mlst
                                        ? "211-Features:\r\n UTF8\r\n MLST type*;size*;modify*;\r\n211 End"
                                        : "211-Features:\r\n UTF8\r\n211 End");
                    case "PASV" -> connection.openPassive();
                    case "QUIT" -> {
                        connection.reply("221 bye");
                        return;
                    }
                    default -> connection.reply("502 not implemented");
                }
            }
        } catch (IOException | InterruptedException e) {
            // the client went away or the stub was closed: the test looks at what the client saw
        }
    }

    @Override
    public void close() throws IOException {
        closed.countDown();
        socket.close();
    }
}
