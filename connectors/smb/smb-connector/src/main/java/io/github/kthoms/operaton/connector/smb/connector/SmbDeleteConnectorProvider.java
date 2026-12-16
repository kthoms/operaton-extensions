/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.connector;

import io.github.kthoms.operaton.connector.smb.internal.SmbAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code smb-delete} with the Connect SPI. */
public final class SmbDeleteConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SmbAction.DELETE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SmbConnector(SmbAction.DELETE);
    }
}
