/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code notion}: the parameters are documented in the README. */
public final class NotionRequest extends AbstractConnectorRequest<NotionResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    NotionRequest(NotionConnector connector) {
        super((Connector<ConnectorRequest<NotionResponse>>) (Connector) connector);
    }
}
