/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

/**
 * A Shopify call cannot be made: invalid configuration, invalid call parameters, a credentials problem
 * or a transport failure. Messages never contain the access token, a webhook secret or record data.
 */
public class ShopifyException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ShopifyException(String message) {
        super(message);
    }

    public ShopifyException(String message, Throwable cause) {
        super(message, cause);
    }
}
