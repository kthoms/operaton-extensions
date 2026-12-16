/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab.connector;

import io.github.kthoms.operaton.connector.gitlab.internal.GitlabAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code gitlab-comment-create} with the Connect SPI. */
public final class CommentCreateConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GitlabAction.COMMENT_CREATE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GitlabConnector(GitlabAction.COMMENT_CREATE);
    }
}
