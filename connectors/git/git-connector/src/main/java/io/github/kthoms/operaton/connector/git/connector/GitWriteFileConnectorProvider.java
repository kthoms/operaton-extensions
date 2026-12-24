/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.connector;

import io.github.kthoms.operaton.connector.git.internal.GitOperation;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code git-write-file} with the Connect SPI. */
public final class GitWriteFileConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return GitOperation.WRITE_FILE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new GitConnector(GitOperation.WRITE_FILE);
    }
}
