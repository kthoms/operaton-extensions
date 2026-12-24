/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of an {@code influxdb-*} connector: the parameters are documented in the README. */
public final class InfluxdbRequest extends AbstractConnectorRequest<InfluxdbResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    InfluxdbRequest(InfluxdbConnector connector) {
        super((Connector<ConnectorRequest<InfluxdbResponse>>) (Connector) connector);
    }
}
