/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github.connector;

import io.github.kthoms.operaton.connector.github.internal.GithubAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code github-issue-update} with the Connect SPI. */
public final class IssueUpdateConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GithubAction.ISSUE_UPDATE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GithubConnector(GithubAction.ISSUE_UPDATE);
    }
}
