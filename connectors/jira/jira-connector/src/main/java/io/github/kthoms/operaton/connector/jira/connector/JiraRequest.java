/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Jira connector: the parameters are documented in the README. */
public final class JiraRequest extends AbstractConnectorRequest<JiraResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    JiraRequest(JiraConnector connector) {
        super((Connector<ConnectorRequest<JiraResponse>>) (Connector) connector);
    }
}
