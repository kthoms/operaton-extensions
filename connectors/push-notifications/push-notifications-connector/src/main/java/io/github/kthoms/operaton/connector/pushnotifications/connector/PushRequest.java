/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code push-send}: the parameters are documented in the README. */
public final class PushRequest extends AbstractConnectorRequest<PushResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    PushRequest(PushSendConnector connector) {
        super((Connector<ConnectorRequest<PushResponse>>) (Connector) connector);
    }
}
