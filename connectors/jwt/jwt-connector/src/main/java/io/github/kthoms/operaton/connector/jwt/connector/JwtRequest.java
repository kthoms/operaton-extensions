/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a {@code jwt-*} connector: the parameters are documented in the README. */
public final class JwtRequest extends AbstractConnectorRequest<JwtResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    JwtRequest(JwtConnector connector) {
        super((Connector<ConnectorRequest<JwtResponse>>) (Connector) connector);
    }
}
