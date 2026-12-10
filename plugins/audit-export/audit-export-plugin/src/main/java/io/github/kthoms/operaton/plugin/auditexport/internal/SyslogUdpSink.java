/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import io.github.kthoms.operaton.plugin.auditexport.AuditEvent;
import io.github.kthoms.operaton.plugin.auditexport.AuditExportException;
import io.github.kthoms.operaton.plugin.auditexport.AuditSink;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Sends one datagram per event. UDP is not acknowledged: a batch counts as delivered when the operating system took
 * every datagram, so datagrams lost on the network or in the receiver are lost for good. A message longer than the
 * configured maximum is a failure (it is never truncated).
 */
public final class SyslogUdpSink implements AuditSink {

    private final String host;
    private final int port;
    private final EventEncoder encoder;
    private final int maxMessageBytes;
    private final Duration timeout;

    public SyslogUdpSink(String host, int port, EventEncoder encoder, int maxMessageBytes, Duration timeout) {
        this.host = host;
        this.port = port;
        this.encoder = encoder;
        this.maxMessageBytes = maxMessageBytes;
        this.timeout = timeout;
    }

    @Override
    public String describe() {
        return "syslog-udp://" + host + ":" + port;
    }

    @Override
    public void send(List<AuditEvent> batch) {
        InetSocketAddress address = new InetSocketAddress(host, port);
        if (address.isUnresolved()) {
            throw new AuditExportException("syslog UDP host " + host + " cannot be resolved");
        }
        // every datagram is encoded and checked before the first is sent, so an oversized event fails the batch without
        // sending the events before it again on every retry
        List<byte[]> messages = new ArrayList<>(batch.size());
        for (AuditEvent event : batch) {
            byte[] message = encoder.line(event, true).getBytes(StandardCharsets.UTF_8);
            if (message.length > maxMessageBytes) {
                throw new AuditExportException("event " + event.id() + " is " + message.length
                        + " bytes as a syslog message, more than syslogMaxMessageBytes=" + maxMessageBytes);
            }
            messages.add(message);
        }
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout((int) timeout.toMillis());
            socket.connect(address);
            for (byte[] message : messages) {
                socket.send(new DatagramPacket(message, message.length));
            }
        } catch (IOException e) {
            throw new AuditExportException(
                    "syslog UDP send to " + host + ":" + port + " failed: "
                            + e.getClass().getSimpleName() + ": " + e.getMessage(),
                    e);
        }
    }
}
