/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.io.Reader;
import java.net.Socket;
import java.security.GeneralSecurityException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import org.apache.commons.net.ftp.FTPSClient;

/**
 * An {@link FTPSClient}: explicit TLS ({@code AUTH TLS}) or implicit TLS. Its data connections resume the TLS session
 * of the control connection, see {@link TlsSessionReuse}.
 */
class TlsFtpClient extends FTPSClient implements DataChannel {

    private final javax.net.ssl.SSLContext context;

    private TlsFtpClient(boolean implicit, javax.net.ssl.SSLContext context) {
        super(implicit, context);
        this.context = context;
    }

    /**
     * @param trustManager checks the server certificate chain
     * @param host the host name of the server, the identity under which the control session is cached
     */
    static TlsFtpClient create(boolean implicit, TrustManager trustManager, String host)
            throws GeneralSecurityException {
        // the context asks the client for the port of its control connection, so the client is made after it
        TlsFtpClient[] holder = new TlsFtpClient[1];
        TlsFtpClient client = new TlsFtpClient(
                implicit,
                TlsSessionReuse.context(
                        trustManager, host, () -> holder[0] == null ? 0 : holder[0].getRemotePort(), raw -> {
                            CallDeadline current = holder[0].deadline;
                            if (current != null) {
                                current.track(raw);
                            }
                        }));
        holder[0] = client;
        return client;
    }

    private volatile CallDeadline deadline;
    private volatile javax.net.SocketFactory baseSockets = javax.net.SocketFactory.getDefault();

    @Override
    public void trackWith(CallDeadline deadline, javax.net.SocketFactory base) {
        this.baseSockets = base;
        this.deadline = deadline;
        // control connection and plain data connections; execPROT P replaces it with the TLS context's factory, whose
        // sockets are reported by ResumingSslSocket before they connect
        setSocketFactory(new TrackingSocketFactory(deadline, baseSockets));
        setServerSocketFactory(new TrackingServerSockets(deadline));
    }

    /**
     * Commons Net replaces the server socket factory when it sets up TLS: its factory hands out TLS server sockets,
     * whose accepted sockets cannot be closed below the TLS layer. Active-mode data connections are listened for on a
     * plain tracked server socket instead, and TLS (client mode, as for every FTPS data connection) is put on the
     * accepted socket here.
     */
    private void installActiveModeTracking(boolean protectedData) {
        CallDeadline current = deadline;
        if (current != null) {
            setServerSocketFactory(
                    protectedData
                            ? new TrackingServerSockets(
                                    current,
                                    // the same session as the control connection (servers with require_ssl_reuse)
                                    raw -> context.getSocketFactory()
                                            .createSocket(raw, _hostname_, getRemotePort(), true),
                                    this::getRemotePort)
                            : new TrackingServerSockets(current));
        }
    }

    @Override
    public void execPROT(String level) throws IOException {
        // PROT sets the server socket factory again, to Commons Net's TLS one: put ours back afterwards
        super.execPROT(level);
        installActiveModeTracking("P".equals(level));
        if (!"P".equals(level) && deadline != null) {
            setSocketFactory(new TrackingSocketFactory(deadline, baseSockets));
        }
    }

    /** Reports a socket only while it is the raw TCP socket: the TLS layer must never be closed by the deadline. */
    private void trackRaw(Socket socket) {
        if (!(socket instanceof SSLSocket)) {
            CallDeadline current = deadline;
            if (current != null) {
                current.track(socket);
            }
        }
    }

    @Override
    protected void _connectAction_(Reader socketIsReader) throws IOException {
        // the welcome message is read in here: the limits apply from the first byte; with implicit TLS the socket is
        // the TLS one by now and was reported by sslNegotiation
        trackRaw(_socket_);
        super._connectAction_(
                socketIsReader != null
                        ? BoundedControlReader.bound(socketIsReader)
                        : BoundedControlReader.overSocket(_socket_, getControlEncoding()));
    }

    @Override
    protected void sslNegotiation() throws IOException {
        // the raw socket, before the TLS layer replaces it: the deadline reaches it during the handshake too
        trackRaw(_socket_);
        super.sslNegotiation();
        installActiveModeTracking(false);
        // the negotiation replaces the control streams
        _controlInput_ = BoundedControlReader.over(_socket_, getControlEncoding());
    }

    @Override
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
