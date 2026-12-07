/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of the {@code ssh-exec} connector: the parameters are documented in the README. */
public final class SshExecRequest extends AbstractConnectorRequest<SshExecResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    SshExecRequest(SshExecConnector connector) {
        super((Connector<ConnectorRequest<SshExecResponse>>) (Connector) connector);
    }
}
