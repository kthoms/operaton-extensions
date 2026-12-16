/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.connector;

import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code zendesk-get-ticket} with the Connect SPI. */
public final class GetTicketConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ZendeskAction.GET_TICKET.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ZendeskConnector(ZendeskAction.GET_TICKET);
    }
}
