/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a BigQuery connector: the parameters are documented in the README. */
public final class BigqueryRequest extends AbstractConnectorRequest<BigqueryResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    BigqueryRequest(BigqueryConnector connector) {
        super((Connector<ConnectorRequest<BigqueryResponse>>) (Connector) connector);
    }
}
