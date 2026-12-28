/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a {@code git-*} connector: the parameters are documented in the README. */
public final class GitRequest extends AbstractConnectorRequest<GitResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GitRequest(GitConnector connector) {
        super((Connector<ConnectorRequest<GitResponse>>) (Connector) connector);
    }
}
