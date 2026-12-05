/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code google-workspace}: the parameters are documented in the README. */
public final class GoogleWorkspaceRequest extends AbstractConnectorRequest<GoogleWorkspaceResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GoogleWorkspaceRequest(GoogleWorkspaceConnector connector) {
        super((Connector<ConnectorRequest<GoogleWorkspaceResponse>>) (Connector) connector);
    }
}
