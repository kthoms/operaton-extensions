/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.io.Reader;
import java.net.Socket;
import java.security.GeneralSecurityException;
import javax.net.ssl.TrustManager;
import org.apache.commons.net.ftp.FTPSClient;

/**
 * An {@link FTPSClient}: explicit TLS ({@code AUTH TLS}) or implicit TLS. Its data connections resume the TLS session
 * of the control connection, see {@link TlsSessionReuse}.
 */
class TlsFtpClient extends FTPSClient implements DataChannel {

    private TlsFtpClient(boolean implicit, javax.net.ssl.SSLContext context) {
        super(implicit, context);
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
                TlsSessionReuse.context(trustManager, host, () -> holder[0] == null ? 0 : holder[0].getRemotePort()));
        holder[0] = client;
        return client;
    }

    @Override
    protected void _connectAction_(Reader socketIsReader) throws IOException {
        // the welcome message is read in here: the limits apply from the first byte
        super._connectAction_(
                socketIsReader != null
                        ? BoundedControlReader.bound(socketIsReader)
                        : BoundedControlReader.overSocket(_socket_, getControlEncoding()));
    }

    @Override
    protected void sslNegotiation() throws IOException {
        super.sslNegotiation();
        // the negotiation replaces the control streams
        _controlInput_ = BoundedControlReader.over(_socket_, getControlEncoding());
    }

    @Override
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
