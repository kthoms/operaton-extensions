/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a GitLab connector: the parameters are documented in the README. */
public final class GitlabRequest extends AbstractConnectorRequest<GitlabResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    GitlabRequest(GitlabConnector connector) {
        super((Connector<ConnectorRequest<GitlabResponse>>) (Connector) connector);
    }
}
