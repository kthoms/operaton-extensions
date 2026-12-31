/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

/** Builds the shops of {@code operaton.cfg.xml} from the WireMock port that {@link AbstractEngineTest} publishes. */
public final class TestShops {

    /** The token of the {@code wide} shop: differs from the {@code store} token to tell the shops apart. */
    public static final String WIDE_TOKEN = "shpat_fake_test_token_0002";

    private TestShops() {}

    public static ShopifyShopConfig store() {
        return Fixture.shop(System.getProperty("shopify.test.wiremock"));
    }

    /** The same fake with {@code string-variable-limit} raised to 4000 (databases other than Oracle). */
    public static ShopifyShopConfig wide() {
        ShopifyShopConfig config = store();
        config.setAccessToken(WIDE_TOKEN);
        config.setStringVariableLimit(ShopifyShopConfig.MAX_STRING_VARIABLE_LIMIT);
        return config;
    }
}
