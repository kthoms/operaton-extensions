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
import java.util.function.Function;

/**
 * A server that answers each command line with whatever the test scripts: it is how a hostile or broken server is
 * played (replies with payloads, malformed replies). Control connection only; a test that needs a data connection
 * uses {@link FtpTestServer}.
 */
final class ScriptedFtpServer implements AutoCloseable {

    private final ServerSocket socket;
    private final Thread thread;
    private final List<String> received = new CopyOnWriteArrayList<>();

    /**
     * @param banner the first line the server sends, with the line end
     * @param responder the reply (with line ends) to a command line, or {@code null} to close the connection
     */
    ScriptedFtpServer(String banner, Function<String, String> responder) throws IOException {
        socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        thread = new Thread(() -> serve(banner, responder), "scripted-ftp-server");
        thread.setDaemon(true);
        thread.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    List<String> received() {
        return List.copyOf(received);
    }

    private void serve(String banner, Function<String, String> responder) {
        while (!socket.isClosed()) {
            try (Socket client = socket.accept()) {
                OutputStream out = client.getOutputStream();
                out.write(banner.getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                BufferedReader in =
                        new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
                String line;
                while ((line = in.readLine()) != null) {
                    received.add(line);
                    String reply = responder.apply(line);
                    if (reply == null) {
                        break;
                    }
                    out.write(reply.getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                }
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    // the client went away; the next connection is served
                    continue;
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
