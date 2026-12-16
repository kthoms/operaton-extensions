/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.connector;

import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code zendesk-update-ticket} with the Connect SPI. */
public final class UpdateTicketConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ZendeskAction.UPDATE_TICKET.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ZendeskConnector(ZendeskAction.UPDATE_TICKET);
    }
}
