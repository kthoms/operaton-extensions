/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.connector;

import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code webdav-delete} with the Connect SPI. */
public final class WebdavDeleteConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return WebdavAction.DELETE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new WebdavConnector(WebdavAction.DELETE);
    }
}
