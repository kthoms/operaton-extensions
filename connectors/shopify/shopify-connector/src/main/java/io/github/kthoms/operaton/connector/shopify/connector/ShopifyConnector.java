/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.connector;

import io.github.kthoms.operaton.connector.shopify.ShopifyException;
import io.github.kthoms.operaton.connector.shopify.ShopifyRegistry;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnector;
import org.operaton.connect.impl.AbstractRequestInvocation;

/**
 * The {@code shopify} connector. Stateless apart from its interceptors, so the single
 * instance that the Connect SPI hands to every service task is safe under the job executor.
 */
public final class ShopifyConnector extends AbstractConnector<ShopifyRequest, ShopifyResponse> {

    /** The connector id used in {@code operaton:connectorId}. */
    public static final String ID = "shopify";

    ShopifyConnector() {
        super(ID);
    }

    @Override
    public ShopifyRequest createRequest() {
        return new ShopifyRequest(this);
    }

    @Override
    public ShopifyResponse execute(ShopifyRequest request) {
        AbstractRequestInvocation<ShopifyConnector> invocation =
                new AbstractRequestInvocation<>(this, request, requestInterceptors) {
                    @Override
                    public Object invokeTarget() {
                        return ShopifyRegistry.current().execute(request.getRequestParameters(), true);
                    }
                };
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) invocation.proceed();
            return new ShopifyResponse(result);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new ShopifyException(
                    "Connector '" + ID + "' failed: " + e.getClass().getSimpleName(), e);
        }
    }
}
