/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of an FTP connector: the parameters are documented in the README. */
public final class FtpRequest extends AbstractConnectorRequest<FtpResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    FtpRequest(FtpConnector connector) {
        super((Connector<ConnectorRequest<FtpResponse>>) (Connector) connector);
    }
}
