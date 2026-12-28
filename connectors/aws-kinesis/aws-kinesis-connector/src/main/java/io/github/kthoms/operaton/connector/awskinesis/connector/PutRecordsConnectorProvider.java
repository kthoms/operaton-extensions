/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.connector;

import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code kinesis-put-records} with the Operaton Connect SPI ({@code META-INF/services}). */
public class PutRecordsConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return OutboundConnector.PUT_RECORDS;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new OutboundConnector(OutboundConnector.PUT_RECORDS);
    }
}
