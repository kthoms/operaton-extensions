/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code whatsapp-business-send}: the parameters are documented in the README. */
public final class WhatsappRequest extends AbstractConnectorRequest<WhatsappResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    WhatsappRequest(WhatsappConnector connector) {
        super((Connector<ConnectorRequest<WhatsappResponse>>) (Connector) connector);
    }
}
