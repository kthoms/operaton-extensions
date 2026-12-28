/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.connector;

import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code confluence-add-comment} with the Connect SPI. */
public final class AddCommentConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return ConfluenceAction.ADD_COMMENT.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new ConfluenceConnector(ConfluenceAction.ADD_COMMENT);
    }
}
