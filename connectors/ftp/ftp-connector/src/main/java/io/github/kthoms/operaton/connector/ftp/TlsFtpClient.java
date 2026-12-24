/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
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
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
