/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.connector;

import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Provides the connector {@code payments-capture}. */
public final class CaptureConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return PaymentsAction.CAPTURE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new PaymentsConnector(PaymentsAction.CAPTURE);
    }
}
