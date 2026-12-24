/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import javax.net.SocketFactory;

/**
 * Hands out plain TCP sockets that are reported to the {@link CallDeadline} <em>before</em> they connect, so that a
 * connection attempt that hangs (a host that drops packets) is closed at the deadline instead of running for the whole
 * connect-timeout. Commons Net asks for an unconnected socket ({@link #createSocket()}) for the control connection and
 * for plain passive data connections and connects it itself; the other overloads connect here.
 */
final class TrackingSocketFactory extends SocketFactory {

    private final CallDeadline deadline;
    private final SocketFactory base;

    TrackingSocketFactory(CallDeadline deadline, SocketFactory base) {
        this.deadline = deadline;
        this.base = base;
    }

    @Override
    public Socket createSocket() throws IOException {
        Socket socket = base.createSocket();
        deadline.track(socket);
        return socket;
    }

    private Socket connected(SocketAddress remote, InetAddress localAddress, int localPort) throws IOException {
        Socket socket = createSocket();
        try {
            if (localAddress != null) {
                socket.bind(new InetSocketAddress(localAddress, localPort));
            }
            socket.connect(remote);
            return socket;
        } catch (IOException | RuntimeException e) {
            try {
                socket.close();
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return connected(new InetSocketAddress(host, port), null, 0);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localAddress, int localPort) throws IOException {
        return connected(new InetSocketAddress(host, port), localAddress, localPort);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return connected(new InetSocketAddress(host, port), null, 0);
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
            throws IOException {
        return connected(new InetSocketAddress(address, port), localAddress, localPort);
    }
}
