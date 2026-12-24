/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.connector;

import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code ftp-mkdir} with the Connect SPI. */
public final class FtpMkdirConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return FtpAction.MKDIR.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new FtpConnector(FtpAction.MKDIR);
    }
}
