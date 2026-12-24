/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.connector;

import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code ftp-delete} with the Connect SPI. */
public final class FtpDeleteConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return FtpAction.DELETE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new FtpConnector(FtpAction.DELETE);
    }
}
