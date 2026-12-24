/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.net.Socket;
import org.apache.commons.net.ftp.FTPSClient;

/** An {@link FTPSClient}: explicit TLS ({@code AUTH TLS}) or implicit TLS. */
class TlsFtpClient extends FTPSClient implements DataChannel {

    TlsFtpClient(boolean implicit) {
        super("TLS", implicit);
    }

    @Override
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
