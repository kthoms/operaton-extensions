/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.connector;

import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;

/** Registers connector {@code stripe-billing-subscription-retrieve} with the Connect SPI. */
public final class SubscriptionRetrieveConnectorProvider implements ConnectorProvider {

    @Override
    public String getConnectorId() {
        return StripeAction.SUBSCRIPTION_RETRIEVE.id();
    }

    @Override
    public Connector<?> createConnectorInstance() {
        return new StripeConnector(StripeAction.SUBSCRIPTION_RETRIEVE);
    }
}
