/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.connector;

import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Provides the connector {@code payments-cancel}. */
public final class CancelConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return PaymentsAction.CANCEL.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new PaymentsConnector(PaymentsAction.CANCEL);
    }
}
