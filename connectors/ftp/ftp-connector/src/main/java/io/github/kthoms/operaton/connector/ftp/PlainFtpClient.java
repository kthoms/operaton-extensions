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

    private volatile CallDeadline deadline;
    private volatile javax.net.SocketFactory baseSockets = javax.net.SocketFactory.getDefault();

    @Override
    public void trackWith(CallDeadline deadline, javax.net.SocketFactory base) {
        this.baseSockets = base;
        this.deadline = deadline;
        setSocketFactory(new TrackingSocketFactory(deadline, baseSockets));
        setServerSocketFactory(new TrackingServerSockets(deadline));
    }

    private void track(Socket socket) {
        CallDeadline current = deadline;
        if (current != null) {
            current.track(socket);
        }
    }

    @Override
    protected Socket _openDataConnection_(String command, String argument) throws IOException {
        Socket socket = super._openDataConnection_(command, argument);
        if (socket != null) {
            track(socket);
        }
        return socket;
    }

    @Override
    protected void _connectAction_(Reader socketIsReader) throws IOException {
        // the welcome message is read in here: the limits apply from the first byte
        track(_socket_);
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
