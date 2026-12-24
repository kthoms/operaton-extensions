/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.net.Socket;
import javax.net.SocketFactory;

/**
 * Gives {@link FtpSession} the data connection of a command: Commons Net keeps that method protected,
 * so the session needs it to read a listing with limits that {@code listFiles} does not offer.
 */
interface DataChannel {

    /**
     * Sends {@code command} with {@code argument} and opens the data connection (passive or active, with TLS
     * when the control connection has it).
     *
     * @return the data connection, or {@code null} when the server refused the command (see the reply code)
     */
    Socket openData(String command, String argument) throws IOException;

    /**
     * Reports every raw TCP socket of this client, control and data connections (passive, and active with its
     * listening socket), as soon as it exists (before a TLS handshake) and never a TLS socket, so that the call
     * deadline can close it without touching the TLS layer.
     */
    void trackWith(CallDeadline deadline, SocketFactory base);
}
