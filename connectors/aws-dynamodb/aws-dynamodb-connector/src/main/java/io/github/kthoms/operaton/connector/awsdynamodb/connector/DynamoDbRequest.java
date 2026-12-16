/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a DynamoDB connector: the parameters are documented in the README. */
public final class DynamoDbRequest extends AbstractConnectorRequest<DynamoDbResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    DynamoDbRequest(DynamoDbConnector connector) {
        super((Connector<ConnectorRequest<DynamoDbResponse>>) (Connector) connector);
    }
}
