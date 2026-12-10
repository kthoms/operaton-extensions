/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

import io.github.kthoms.operaton.plugin.auditexport.AuditEvent;
import io.github.kthoms.operaton.plugin.auditexport.AuditExportException;
import io.github.kthoms.operaton.plugin.auditexport.AuditSink;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Sends a batch over one new TCP connection (connect, write, flush, close), framed as RFC 6587 octet counting or as
 * newline-delimited lines. TCP gives no acknowledgement from the receiving application: a batch counts as delivered
 * when it was written and the connection closed without error, so a receiver that dies after the kernel accepted the
 * bytes loses them. The whole batch has a deadline; on expiry the socket is closed to free the blocked write.
 */
public final class SyslogTcpSink implements AuditSink {

    /** How messages are delimited on the stream. */
    public enum Framing {
        /** RFC 6587 octet counting: {@code <length> <message>}; messages may contain line breaks. */
        OCTET_COUNTING,
        /** RFC 6587 non-transparent framing: one message per line, terminated by LF. */
        NEWLINE
    }

    private final String host;
    private final int port;
    private final EventEncoder encoder;
    private final Framing framing;
    private final Duration timeout;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "audit-export-syslog-tcp");
        t.setDaemon(true);
        return t;
    });

    public SyslogTcpSink(String host, int port, EventEncoder encoder, Framing framing, Duration timeout) {
        this.host = host;
        this.port = port;
        this.encoder = encoder;
        this.framing = framing;
        this.timeout = timeout;
    }

    @Override
    public String describe() {
        return "syslog-tcp://" + host + ":" + port;
    }

    @Override
    public void send(List<AuditEvent> batch) {
        byte[] payload = payload(batch);
        AtomicReference<Socket> socketRef = new AtomicReference<>();
        Future<?> task = writer.submit(() -> {
            try (Socket socket = new Socket()) {
                socketRef.set(socket);
                socket.connect(new InetSocketAddress(host, port), (int) timeout.toMillis());
                OutputStream out = socket.getOutputStream();
                out.write(payload);
                out.flush();
            }
            return null;
        });
        try {
            task.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            closeQuietly(socketRef.get());
            throw new AuditExportException(
                    "syslog TCP send to " + host + ":" + port + " exceeded " + timeout.toMillis() + " ms", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw new AuditExportException(
                    "syslog TCP send to " + host + ":" + port + " failed: "
                            + cause.getClass().getSimpleName() + ": " + cause.getMessage(),
                    cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            closeQuietly(socketRef.get());
            throw new AuditExportException("syslog TCP send to " + host + ":" + port + " was interrupted", e);
        }
    }

    private byte[] payload(List<AuditEvent> batch) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (AuditEvent event : batch) {
            byte[] message = encoder.line(event, true).getBytes(StandardCharsets.UTF_8);
            if (framing == Framing.OCTET_COUNTING) {
                out.writeBytes((message.length + " ").getBytes(StandardCharsets.US_ASCII));
                out.writeBytes(message);
            } else {
                out.writeBytes(message);
                out.write('\n');
            }
        }
        return out.toByteArray();
    }

    /** Releases a socket that a timed-out write is blocked on; the failure itself is reported by the caller. */
    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException e) {
                // the caller throws the timeout; this close only frees the blocked writer thread
                org.slf4j.LoggerFactory.getLogger(SyslogTcpSink.class)
                        .debug("closing a timed-out syslog socket failed: {}", e.toString());
            }
        }
    }

    @Override
    public void close() {
        writer.shutdownNow();
    }
}
