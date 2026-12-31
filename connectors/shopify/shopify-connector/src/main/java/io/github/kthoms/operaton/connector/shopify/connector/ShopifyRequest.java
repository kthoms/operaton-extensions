/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of {@code shopify}: the parameters are documented in the README. */
public final class ShopifyRequest extends AbstractConnectorRequest<ShopifyResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ShopifyRequest(ShopifyConnector connector) {
        super((Connector<ConnectorRequest<ShopifyResponse>>) (Connector) connector);
    }
}
