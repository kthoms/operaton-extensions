/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.io.Reader;
import java.net.Socket;
import java.util.function.Consumer;
import org.apache.commons.net.ftp.FTPClient;

/** An {@link FTPClient} without encryption. */
class PlainFtpClient extends FTPClient implements DataChannel {

    private volatile Consumer<Socket> dataSockets = socket -> {};

    @Override
    public void trackDataSockets(Consumer<Socket> listener) {
        dataSockets = listener;
    }

    @Override
    public void closeControlConnection() {
        try {
            if (_socket_ != null) {
                _socket_.close();
            }
        } catch (IOException e) {
            // the connection is being torn down on purpose; the blocked read fails either way
        }
    }

    @Override
    protected Socket _openDataConnection_(String command, String argument) throws IOException {
        Socket socket = super._openDataConnection_(command, argument);
        if (socket != null) {
            dataSockets.accept(socket);
        }
        return socket;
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
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
