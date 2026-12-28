/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.function.Function;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;

/**
 * Like {@link ScriptedFtpServer}, but the control connection is TLS: implicit (TLS from the first byte, the banner
 * is sent through TLS) or explicit (a plain banner, {@code 234} for {@code AUTH TLS}, then TLS). Every command after
 * the TLS setup is answered by the test's responder; the banner is whatever the test scripts.
 */
final class TlsScriptedFtpServer implements AutoCloseable {

    private final ServerSocket socket;
    private final SSLContext context;
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(TlsScriptedFtpServer.class);

    /** Writes one reply that starts with this character slowly, one byte per {@link #TRICKLE_PAUSE_MILLIS}. */
    static final char TRICKLE = '\u0001';

    static final long TRICKLE_PAUSE_MILLIS = 200;

    /** What the server does on the data connection of {@code LIST}, {@code RETR} or {@code STOR}. */
    interface DataHandler {
        void handle(String command, java.net.Socket data) throws IOException, InterruptedException;
    }

    private final java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
    private final DataHandler data;
    private final boolean implicit;
    private final java.util.List<IOException> errors = new java.util.concurrent.CopyOnWriteArrayList<>();

    TlsScriptedFtpServer(Path keyStore, boolean implicit, String banner, Function<String, String> responder)
            throws IOException, GeneralSecurityException {
        this(keyStore, implicit, banner, responder, null);
    }

    private TlsScriptedFtpServer(
            Path keyStore, boolean implicit, String banner, Function<String, String> responder, DataHandler data)
            throws IOException, GeneralSecurityException {
        this.data = data;
        this.implicit = implicit;
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStore)) {
            store.load(in, TestCertificates.PASSWORD.toCharArray());
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, TestCertificates.PASSWORD.toCharArray());
        context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        Thread thread = new Thread(() -> serve(banner, responder), "tls-scripted-ftp-server");
        thread.setDaemon(true);
        thread.start();
    }

    /** The I/O failures of the connections served so far. */
    java.util.List<IOException> errors() {
        return java.util.List.copyOf(errors);
    }

    /**
     * A server that also answers the usual commands itself (login, {@code PBSZ}, {@code PROT}, {@code PASV}, a
     * listing of one file) wherever {@code control} returns {@code null}, and runs {@code data} on the TLS data
     * connection of {@code LIST}, {@code RETR} and {@code STOR}.
     */
    static TlsScriptedFtpServer full(
            Path keyStore, boolean implicit, Function<String, String> control, DataHandler data)
            throws IOException, GeneralSecurityException {
        return new TlsScriptedFtpServer(keyStore, implicit, "220 ready\r\n", control, data);
    }

    int port() {
        return socket.getLocalPort();
    }

    private Socket upgrade(Socket client) throws IOException {
        SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(client, null, client.getPort(), true);
        tls.setUseClientMode(false);
        tls.startHandshake();
        return tls;
    }

    private static Socket connectBack(java.net.InetSocketAddress target) throws IOException {
        Socket socket = new Socket();
        socket.connect(target, 5000);
        return socket;
    }

    private static void write(OutputStream out, String reply) throws IOException, InterruptedException {
        if (reply.charAt(0) == TRICKLE) {
            for (byte b : reply.substring(1).getBytes(StandardCharsets.ISO_8859_1)) {
                out.write(b);
                out.flush();
                Thread.sleep(TRICKLE_PAUSE_MILLIS);
            }
            return;
        }
        out.write(reply.getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    /** Blocks until the server is closed: a peer that does not read. */
    void awaitClose() throws InterruptedException {
        closed.await();
    }

    private void serve(String banner, Function<String, String> responder) {
        while (!socket.isClosed()) {
            Socket accepted;
            try {
                accepted = socket.accept();
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    errors.add(e);
                    LOG.info("TLS scripted FTP server: accept failed with {}", e.toString());
                }
                continue;
            }
            // one thread per connection: a stuck connection must not keep the next one waiting
            Thread thread = new Thread(() -> handle(accepted, banner, responder), "tls-scripted-ftp-connection");
            thread.setDaemon(true);
            thread.start();
        }
    }

    private void handle(Socket accepted, String banner, Function<String, String> responder) {
        {
            try (Socket plain = accepted) {
                Socket client = plain;
                if (implicit) {
                    client = upgrade(plain);
                }
                OutputStream out = client.getOutputStream();
                out.write(banner.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                BufferedReader in =
                        new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                if (!implicit) {
                    String auth = in.readLine();
                    if (auth == null || !auth.startsWith("AUTH")) {
                        return;
                    }
                    out.write("234 go ahead\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    client = upgrade(plain);
                    out = client.getOutputStream();
                    in = new BufferedReader(
                            new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                }
                String line;
                ServerSocket passive = null;
                java.net.InetSocketAddress active = null;
                try {
                    while ((line = in.readLine()) != null) {
                        String reply = responder.apply(line);
                        if (reply == null && data != null) {
                            String command = line.split(" ", 2)[0].toUpperCase(java.util.Locale.ROOT);
                            switch (command) {
                                case "USER" -> reply = "331 ok\r\n";
                                case "PASS", "TYPE", "PBSZ", "PROT" -> reply = "200 ok\r\n";
                                case "FEAT" -> reply = "211-Features:\r\n UTF8\r\n211 End\r\n";
                                case "QUIT" -> reply = "221 bye\r\n";
                                case "PASV" -> {
                                    if (passive != null) {
                                        passive.close();
                                    }
                                    passive = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                                    int p = passive.getLocalPort();
                                    reply = "227 Entering Passive Mode (127,0,0,1," + (p >> 8) + "," + (p & 0xff)
                                            + ")\r\n";
                                }
                                case "PORT" -> {
                                    // active mode: h1,h2,h3,h4,p1,p2, the server connects to the client
                                    String[] f = line.substring(5).trim().split(",");
                                    active = new java.net.InetSocketAddress(
                                            f[0] + "." + f[1] + "." + f[2] + "." + f[3],
                                            Integer.parseInt(f[4]) * 256 + Integer.parseInt(f[5]));
                                    reply = "200 ok\r\n";
                                }
                                case "LIST", "RETR", "STOR" -> {
                                    write(out, "150 go\r\n");
                                    try (Socket raw = active != null ? connectBack(active) : passive.accept()) {
                                        Socket tlsData = upgrade(raw);
                                        data.handle(command, tlsData);
                                    }
                                    reply = "226 done\r\n";
                                }
                                default -> reply = "502 no\r\n";
                            }
                        }
                        if (reply == null) {
                            break;
                        }
                        write(out, reply);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    if (passive != null) {
                        passive.close();
                    }
                }
            } catch (IOException e) {
                // the client gives up on purpose (that is the point of the tests), but whatever happened is kept
                // and logged, never swallowed
                if (!socket.isClosed()) {
                    errors.add(e);
                    LOG.info("TLS scripted FTP server: connection ended with {}", e.toString());
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        closed.countDown();
        socket.close();
    }
}
