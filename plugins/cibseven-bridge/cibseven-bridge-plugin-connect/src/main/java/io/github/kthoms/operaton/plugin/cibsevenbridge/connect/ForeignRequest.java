/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The parameters of one call of a CIB seven connector; they are validated by the CIB seven connector's own request. */
final class ForeignRequest extends AbstractConnectorRequest<ForeignResponse> {

    ForeignRequest(Connector<ConnectorRequest<ForeignResponse>> connector) {
        super(connector);
    }
}
