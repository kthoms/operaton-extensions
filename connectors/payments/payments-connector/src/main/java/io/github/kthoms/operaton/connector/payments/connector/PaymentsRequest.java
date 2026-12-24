/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of a payments connector: the parameters of the service task's connector input mapping. */
public final class PaymentsRequest extends AbstractConnectorRequest<PaymentsResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    PaymentsRequest(PaymentsConnector connector) {
        super((Connector<ConnectorRequest<PaymentsResponse>>) (Connector) connector);
    }
}
