/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.connector;

import io.github.kthoms.operaton.connector.msgraph.internal.GraphAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code msgraph-mail-send} with the Connect SPI. */
public final class MailSendConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GraphAction.MAIL_SEND.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GraphConnector(GraphAction.MAIL_SEND);
    }
}
