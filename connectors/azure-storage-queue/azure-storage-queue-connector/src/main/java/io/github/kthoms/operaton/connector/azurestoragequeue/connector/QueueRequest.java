/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a connector of this extension: the parameters are those of its action. */
final class QueueRequest extends AbstractConnectorRequest<QueueResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    QueueRequest(QueueConnector connector) {
        super((Connector<ConnectorRequest<QueueResponse>>) (Connector) connector);
    }
}
