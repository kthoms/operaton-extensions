/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of an SFTP connector: the parameters are documented in the README. */
public final class SftpRequest extends AbstractConnectorRequest<SftpResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    SftpRequest(SftpConnector connector) {
        super((Connector<ConnectorRequest<SftpResponse>>) (Connector) connector);
    }
}
