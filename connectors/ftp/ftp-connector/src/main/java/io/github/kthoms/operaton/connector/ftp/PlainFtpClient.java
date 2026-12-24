/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.io.Reader;
import java.net.Socket;
import org.apache.commons.net.ftp.FTPClient;

/** An {@link FTPClient} without encryption. */
class PlainFtpClient extends FTPClient implements DataChannel {

    @Override
    protected void _connectAction_(Reader socketIsReader) throws IOException {
        // the welcome message is read in here: the limits apply from the first byte
        super._connectAction_(
                socketIsReader != null
                        ? BoundedControlReader.bound(socketIsReader)
                        : BoundedControlReader.overSocket(_socket_, getControlEncoding()));
    }

    @Override
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
