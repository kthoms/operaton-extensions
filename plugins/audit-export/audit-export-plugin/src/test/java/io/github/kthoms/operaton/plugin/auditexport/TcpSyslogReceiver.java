/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** An in-test syslog TCP receiver: reads every connection to its end and records the raw bytes as text. */
final class TcpSyslogReceiver implements AutoCloseable {

    private final ServerSocket server;
    final List<String> connections = new CopyOnWriteArrayList<>();
    private final Thread acceptor;

    TcpSyslogReceiver() {
        try {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the test syslog TCP receiver", e);
        }
        acceptor = new Thread(this::run, "test-syslog-tcp");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    int port() {
        return server.getLocalPort();
    }

    private void run() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                InputStream in = socket.getInputStream();
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                in.transferTo(all);
                connections.add(all.toString(StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (!server.isClosed()) {
                    throw new IllegalStateException("test syslog TCP receiver failed", e);
                }
            }
        }
    }

    /** Splits the bytes of one connection into messages by RFC 6587 octet counting. */
    static List<String> octetCounted(String stream) {
        byte[] bytes = stream.getBytes(StandardCharsets.UTF_8);
        List<String> messages = new java.util.ArrayList<>();
        int pos = 0;
        while (pos < bytes.length) {
            int space = pos;
            while (bytes[space] != ' ') {
                space++;
            }
            int length = Integer.parseInt(new String(bytes, pos, space - pos, StandardCharsets.US_ASCII));
            messages.add(new String(bytes, space + 1, length, StandardCharsets.UTF_8));
            pos = space + 1 + length;
        }
        return messages;
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException e) {
            throw new IllegalStateException("cannot stop the test syslog TCP receiver", e);
        }
    }
}
