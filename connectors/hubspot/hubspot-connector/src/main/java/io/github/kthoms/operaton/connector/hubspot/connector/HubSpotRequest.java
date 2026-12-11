/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.hubspot.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code hubspot}: the parameters are documented in the README. */
public final class HubSpotRequest extends AbstractConnectorRequest<HubSpotResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    HubSpotRequest(HubSpotConnector connector) {
        super((Connector<ConnectorRequest<HubSpotResponse>>) (Connector) connector);
    }
}
