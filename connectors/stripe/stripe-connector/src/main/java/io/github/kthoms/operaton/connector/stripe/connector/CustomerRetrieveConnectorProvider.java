/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.connector;

import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code stripe-customer-retrieve} with the Connect SPI. */
public final class CustomerRetrieveConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return StripeAction.CUSTOMER_RETRIEVE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new StripeConnector(StripeAction.CUSTOMER_RETRIEVE);
    }
}
