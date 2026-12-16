/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.connector;

import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code gitlab-pipeline-run} with the Connect SPI. */
public final class PipelineRunConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GitlabAction.PIPELINE_RUN.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GitlabConnector(GitlabAction.PIPELINE_RUN);
    }
}
