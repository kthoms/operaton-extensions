/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a Stripe connector: the parameters are documented in the README. */
public final class StripeRequest extends AbstractConnectorRequest<StripeResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    StripeRequest(StripeConnector connector) {
        super((Connector<ConnectorRequest<StripeResponse>>) (Connector) connector);
    }
}
