/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** Request of the vector store connectors: the input parameters, see {@link io.github.kthoms.operaton.connector.vectorstore.VectorStoreOperation}. */
public class VectorStoreConnectorRequest extends AbstractConnectorRequest<VectorStoreConnectorResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    public VectorStoreConnectorRequest(VectorStoreConnector connector) {
        super((Connector<ConnectorRequest<VectorStoreConnectorResponse>>) (Connector) connector);
    }
}
