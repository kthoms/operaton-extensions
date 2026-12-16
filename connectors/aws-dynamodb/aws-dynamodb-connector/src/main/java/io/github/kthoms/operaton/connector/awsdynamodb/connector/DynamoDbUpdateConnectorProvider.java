/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.connector;

import io.github.kthoms.operaton.connector.awsdynamodb.internal.DynamoDbAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code aws-dynamodb-update} with the Connect SPI. */
public final class DynamoDbUpdateConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return DynamoDbAction.UPDATE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new DynamoDbConnector(DynamoDbAction.UPDATE);
    }
}
