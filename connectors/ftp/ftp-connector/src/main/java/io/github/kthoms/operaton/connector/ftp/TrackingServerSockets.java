/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.function.IntSupplier;
import javax.net.ServerSocketFactory;

/**
 * The listening sockets of active-mode data connections, reported to the {@link CallDeadline}: the listener itself
 * (closed at the deadline, which ends a wait for a server that never connects back) and every raw socket it accepts
 * (so that a transfer over it is bounded too, before any TLS handshake).
 */
final class TrackingServerSockets extends ServerSocketFactory {

    /** Puts a layer on an accepted raw socket (TLS for an FTPS data connection). */
    @FunctionalInterface
    interface Layer {
        Socket on(Socket raw) throws IOException;
    }

    private final CallDeadline deadline;
    private final Layer layer;
    private final IntSupplier reportedPort;

    TrackingServerSockets(CallDeadline deadline) {
        this(deadline, raw -> raw, () -> 0);
    }

    /**
     * @param reportedPort the port the accepted sockets report as their peer port when it is positive: the JDK finds a
     *     TLS session to resume by the host name and the port of the socket TLS is layered over, so a data connection
     *     reports the port of the control connection to resume its session
     */
    TrackingServerSockets(CallDeadline deadline, Layer layer, IntSupplier reportedPort) {
        this.deadline = deadline;
        this.layer = layer;
        this.reportedPort = reportedPort;
    }

    private final class Tracked extends ServerSocket {
        Tracked(int port, int backlog, InetAddress address) throws IOException {
            super(port, backlog, address);
            deadline.track((ServerSocket) this);
        }

        @Override
        public Socket accept() throws IOException {
            Socket raw = new Socket() {
                @Override
                public int getPort() {
                    int port = reportedPort.getAsInt();
                    return port > 0 ? port : super.getPort();
                }
            };
            implAccept(raw);
            // the raw socket is what the deadline closes; what the caller gets may have TLS on it
            deadline.track(raw);
            return layer.on(raw);
        }
    }

    @Override
    public ServerSocket createServerSocket(int port) throws IOException {
        return new Tracked(port, 50, null);
    }

    @Override
    public ServerSocket createServerSocket(int port, int backlog) throws IOException {
        return new Tracked(port, backlog, null);
    }

    @Override
    public ServerSocket createServerSocket(int port, int backlog, InetAddress address) throws IOException {
        return new Tracked(port, backlog, address);
    }
}
