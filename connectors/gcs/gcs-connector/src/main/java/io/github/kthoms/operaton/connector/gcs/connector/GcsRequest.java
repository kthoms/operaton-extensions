/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Google Cloud Storage connector: the parameters are documented in the README. */
public final class GcsRequest extends AbstractConnectorRequest<GcsResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GcsRequest(GcsConnector connector) {
        super((Connector<ConnectorRequest<GcsResponse>>) (Connector) connector);
    }
}
