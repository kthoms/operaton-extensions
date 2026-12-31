/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.delegate;

import io.github.kthoms.operaton.connector.shopify.ShopifyRegistry;

/**
 * Verifies a Shopify webhook in a service task: the {@code verifyWebhook} operation of {@link
 * ShopifyDelegate} without the {@code operation} input. Reads {@code body} (the raw request body as text or
 * byte array), {@code hmac} (the {@code X-Shopify-Hmac-Sha256} header), optionally {@code shopDomain} (the
 * {@code X-Shopify-Shop-Domain} header), {@code failOnInvalid}, {@code shop} and {@code bpmnErrorCodes}, and
 * writes {@code <resultPrefix>Valid}, {@code <resultPrefix>ResourceId} and, for an invalid webhook with
 * {@code failOnInvalid=false}, {@code <resultPrefix>Reason} (default prefix {@code shopifyWebhook}).
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name.
 */
public class ShopifyWebhookDelegate extends ShopifyDelegate {

    /** The operation this delegate runs. */
    public static final String OPERATION = "verifyWebhook";

    /** Finds the shops through the engine that runs the task. */
    public ShopifyWebhookDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public ShopifyWebhookDelegate(ShopifyRegistry registry) {
        super(registry, OPERATION);
    }

    @Override
    String defaultPrefix() {
        return "shopifyWebhook";
    }
}
