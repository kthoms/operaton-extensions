/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.connector;

import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code jira-search-issues} with the Connect SPI. */
public final class SearchIssuesConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return JiraAction.SEARCH_ISSUES.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new JiraConnector(JiraAction.SEARCH_ISSUES);
    }
}
