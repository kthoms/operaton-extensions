/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Twilio connector: the parameters are documented in the README. */
public final class TwilioRequest extends AbstractConnectorRequest<TwilioResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    TwilioRequest(TwilioConnector connector) {
        super((Connector<ConnectorRequest<TwilioResponse>>) (Connector) connector);
    }
}
