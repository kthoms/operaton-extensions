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

    private final boolean implicit;
    private final java.util.List<IOException> errors = new java.util.concurrent.CopyOnWriteArrayList<>();

    TlsScriptedFtpServer(Path keyStore, boolean implicit, String banner, Function<String, String> responder)
            throws IOException, GeneralSecurityException {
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

    int port() {
        return socket.getLocalPort();
    }

    private Socket upgrade(Socket client) throws IOException {
        SSLSocket tls = (SSLSocket) context.getSocketFactory().createSocket(client, null, client.getPort(), true);
        tls.setUseClientMode(false);
        tls.startHandshake();
        return tls;
    }

    private void serve(String banner, Function<String, String> responder) {
        while (!socket.isClosed()) {
            try (Socket plain = socket.accept()) {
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
                        continue;
                    }
                    out.write("234 go ahead\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    client = upgrade(plain);
                    out = client.getOutputStream();
                    in = new BufferedReader(
                            new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                }
                String line;
                while ((line = in.readLine()) != null) {
                    String reply = responder.apply(line);
                    if (reply == null) {
                        break;
                    }
                    out.write(reply.getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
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
        socket.close();
    }
}
