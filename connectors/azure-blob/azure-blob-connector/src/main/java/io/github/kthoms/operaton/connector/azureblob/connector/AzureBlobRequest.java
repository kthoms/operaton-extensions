/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of an Azure Blob connector: the parameters are documented in the README. */
public final class AzureBlobRequest extends AbstractConnectorRequest<AzureBlobResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    AzureBlobRequest(AzureBlobConnector connector) {
        super((Connector<ConnectorRequest<AzureBlobResponse>>) (Connector) connector);
    }
}
