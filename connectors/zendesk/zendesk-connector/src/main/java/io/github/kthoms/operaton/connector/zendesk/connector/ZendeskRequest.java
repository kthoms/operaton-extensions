/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Zendesk connector: the parameters are documented in the README. */
public final class ZendeskRequest extends AbstractConnectorRequest<ZendeskResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ZendeskRequest(ZendeskConnector connector) {
        super((Connector<ConnectorRequest<ZendeskResponse>>) (Connector) connector);
    }
}
