/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.connector;

import io.github.kthoms.operaton.connector.ssh.internal.SshExecAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code ssh-exec} with the Connect SPI. */
public final class SshExecConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return SshExecAction.ID;
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new SshExecConnector();
    }
}
