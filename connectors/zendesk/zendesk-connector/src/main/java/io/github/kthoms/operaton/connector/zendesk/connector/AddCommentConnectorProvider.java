/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.connector;

import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code zendesk-add-comment} with the Connect SPI. */
public final class AddCommentConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ZendeskAction.ADD_COMMENT.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ZendeskConnector(ZendeskAction.ADD_COMMENT);
    }
}
