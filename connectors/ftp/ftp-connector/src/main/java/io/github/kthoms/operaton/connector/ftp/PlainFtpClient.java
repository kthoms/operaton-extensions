/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.net.Socket;
import org.apache.commons.net.ftp.FTPClient;

/** An {@link FTPClient} without encryption. */
class PlainFtpClient extends FTPClient implements DataChannel {

    @Override
    public Socket openData(String command, String argument) throws IOException {
        return _openDataConnection_(command, argument);
    }
}
