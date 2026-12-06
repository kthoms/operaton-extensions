/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.connector;

import io.github.kthoms.operaton.connector.jira.internal.JiraAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code jira-transition-issue} with the Connect SPI. */
public final class TransitionIssueConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return JiraAction.TRANSITION_ISSUE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new JiraConnector(JiraAction.TRANSITION_ISSUE);
    }
}
