/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** An in-test syslog UDP receiver recording one message per datagram. */
final class UdpSyslogReceiver implements AutoCloseable {

    private final DatagramSocket socket;
    final List<String> messages = new CopyOnWriteArrayList<>();

    UdpSyslogReceiver() {
        try {
            socket = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException("cannot start the test syslog UDP receiver", e);
        }
        Thread reader = new Thread(this::run, "test-syslog-udp");
        reader.setDaemon(true);
        reader.start();
    }

    int port() {
        return socket.getLocalPort();
    }

    private void run() {
        byte[] buffer = new byte[65_535];
        while (!socket.isClosed()) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
                messages.add(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (!socket.isClosed()) {
                    throw new IllegalStateException("test syslog UDP receiver failed", e);
                }
            }
        }
    }

    @Override
    public void close() {
        socket.close();
    }
}
