/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package org.operaton.extensions.connector.sftp.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;
import org.operaton.extensions.connector.sftp.internal.SftpAction;

/** Registers connector {@code sftp-delete} with the Connect SPI. */
public final class SftpDeleteConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SftpAction.DELETE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SftpConnector(SftpAction.DELETE);
    }
}
