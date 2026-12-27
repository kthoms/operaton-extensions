/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The parameters of one call of a Fluxnova 7 connector; they are validated by the Fluxnova 7 connector's own request. */
final class ForeignRequest extends AbstractConnectorRequest<ForeignResponse> {

    ForeignRequest(Connector<ConnectorRequest<ForeignResponse>> connector) {
        super(connector);
    }
}
