/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Shops that point at WireMock, answers in the shapes of the Shopify Admin GraphQL API reference, a
 * recording sleeper and a movable clock.
 */
final class Fixture {

    /** The Admin API access token of the test shops (a throwaway value, not a real token). */
    static final String TOKEN = "shpat_fake_test_token_0001";

    /** The webhook secret (client secret) of the test shops (a throwaway value). */
    static final String SECRET = "fake-webhook-secret-0001";

    /** The shop domain of the test shops. */
    static final String DOMAIN = "operaton-test.myshopify.com";

    /** The GraphQL path at the default API version. */
    static final String PATH = "/admin/api/" + ShopifyShopConfig.DEFAULT_API_VERSION + "/graphql.json";

    private Fixture() {}

    /** A shop whose base URL is the given WireMock base URL, with fast retries. */
    static ShopifyShopConfig shop(String base) {
        ShopifyShopConfig config = new ShopifyShopConfig();
        config.setShopDomain(DOMAIN);
        config.setBaseUrl(base);
        config.setAccessToken(TOKEN);
        config.setWebhookSecret(SECRET);
        fastRetries(config);
        return config;
    }

    /** Three retries with short waits; the worst case (4 x 10 s + 3 x 10 s) stays below the default max-call-duration. */
    static void fastRetries(ShopifyShopConfig config) {
        config.setMaxRetries(3);
        config.setRequestTimeout(Duration.ofSeconds(10));
        config.setRetryDelay(Duration.ofMillis(10));
        config.setMaxRetryWait(Duration.ofSeconds(10));
    }

    static ShopifyClient client(ShopifyShopConfig config, RecordingSleeper sleeper, Clock clock) {
        return new ShopifyRegistry(Map.of("store", config), null, sleeper, clock).shop("store");
    }

    static ShopifyClient client(ShopifyShopConfig config) {
        return client(config, new RecordingSleeper(), Clock.systemUTC());
    }

    static Map<String, Object> params(Object... keysAndValues) {
        Map<String, Object> params = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            params.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return params;
    }

    /** A JSON answer. */
    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json; charset=utf-8")
                .withBody(body);
    }

    /** A successful GraphQL answer with {@code data} and the cost extension of the API reference. */
    static String data(String data) {
        return "{\"data\":" + data + ",\"extensions\":{\"cost\":{\"requestedQueryCost\":12,\"actualQueryCost\":12,"
                + "\"throttleStatus\":{\"maximumAvailable\":2000.0,\"currentlyAvailable\":1988,\"restoreRate\":100.0}}}}";
    }

    /** A THROTTLED answer: the query asks for {@code requested} points, {@code available} are left. */
    static String throttled(int requested, int available, double restoreRate) {
        return "{\"errors\":[{\"message\":\"Throttled\",\"extensions\":{\"code\":\"THROTTLED\","
                + "\"documentation\":\"https://shopify.dev/api/usage/rate-limits\"}}],"
                + "\"extensions\":{\"cost\":{\"requestedQueryCost\":" + requested + ",\"actualQueryCost\":null,"
                + "\"throttleStatus\":{\"maximumAvailable\":2000.0,\"currentlyAvailable\":" + available
                + ",\"restoreRate\":" + restoreRate + "}}}}";
    }

    /** A GraphQL answer with one top-level error of the given code. */
    static String graphqlError(String code, String message) {
        return "{\"errors\":[{\"message\":\"" + message + "\",\"extensions\":{\"code\":\"" + code + "\"}}]}";
    }

    /** An order in the shape the connector's GetOrder query selects (abridged). */
    static String order(String id, String name, String email) {
        return "{\"id\":\"gid://shopify/Order/" + id + "\",\"name\":\"" + name + "\",\"email\":\"" + email + "\","
                + "\"createdAt\":\"2026-11-02T09:15:00Z\",\"displayFinancialStatus\":\"PAID\","
                + "\"displayFulfillmentStatus\":\"UNFULFILLED\",\"tags\":[\"web\"],\"currencyCode\":\"EUR\","
                + "\"totalPriceSet\":{\"shopMoney\":{\"amount\":\"49.90\",\"currencyCode\":\"EUR\"}},"
                + "\"lineItems\":{\"nodes\":[{\"id\":\"gid://shopify/LineItem/11\",\"title\":\"Mug\",\"quantity\":2,"
                + "\"sku\":\"MUG-1\",\"variant\":{\"id\":\"gid://shopify/ProductVariant/21\","
                + "\"inventoryItem\":{\"id\":\"gid://shopify/InventoryItem/31\"}}}]},"
                + "\"fulfillmentOrders\":{\"nodes\":[{\"id\":\"gid://shopify/FulfillmentOrder/41\",\"status\":\"OPEN\","
                + "\"assignedLocation\":{\"location\":{\"id\":\"gid://shopify/Location/51\"}},"
                + "\"lineItems\":{\"nodes\":[{\"id\":\"gid://shopify/FulfillmentOrderLineItem/61\","
                + "\"remainingQuantity\":2,\"lineItem\":{\"id\":\"gid://shopify/LineItem/11\",\"sku\":\"MUG-1\","
                + "\"variant\":{\"inventoryItem\":{\"id\":\"gid://shopify/InventoryItem/31\"}}}}]}}]}}";
    }

    /** The base64 HMAC-SHA256 of {@code body} with {@code secret}: what Shopify sends as X-Shopify-Hmac-Sha256. */
    static String sign(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Records the waits instead of sleeping. */
    static class RecordingSleeper implements Sleeper {
        final List<Duration> waits = new CopyOnWriteArrayList<>();

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }

        List<Duration> waits() {
            return new ArrayList<>(waits);
        }
    }

    /** A clock that only moves when told to. */
    static final class MovableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-11-02T10:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
