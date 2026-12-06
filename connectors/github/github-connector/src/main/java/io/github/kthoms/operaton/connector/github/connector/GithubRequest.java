/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a GitHub connector: the parameters are documented in the README. */
public final class GithubRequest extends AbstractConnectorRequest<GithubResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GithubRequest(GithubConnector connector) {
        super((Connector<ConnectorRequest<GithubResponse>>) (Connector) connector);
    }
}
