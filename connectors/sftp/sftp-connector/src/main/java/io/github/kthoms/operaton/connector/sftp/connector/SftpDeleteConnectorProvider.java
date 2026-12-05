/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.connector;

import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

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
