/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code salesforce}: the parameters are documented in the README. */
public final class SalesforceRequest extends AbstractConnectorRequest<SalesforceResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    SalesforceRequest(SalesforceConnector connector) {
        super((Connector<ConnectorRequest<SalesforceResponse>>) (Connector) connector);
    }
}
