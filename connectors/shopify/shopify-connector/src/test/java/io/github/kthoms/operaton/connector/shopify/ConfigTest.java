/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The startup validation: every invalid setting stops the registry (and so the engine) with a message naming it. */
class ConfigTest {

    private static ShopifyShopConfig valid() {
        ShopifyShopConfig config = new ShopifyShopConfig();
        config.setShopDomain("my-store.myshopify.com");
        config.setAccessToken("shpat_s3cr3t");
        return config;
    }

    private static void refused(Consumer<ShopifyShopConfig> change, String message) {
        ShopifyShopConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> new ShopifyRegistry(Map.of("store", config), null))
                .isInstanceOf(ShopifyException.class)
                .hasMessageContaining("Shopify shop 'store': ")
                .hasMessageContaining(message)
                .hasMessageNotContaining("shpat_s3cr3t");
    }

    @Test
    void theDefaultsAreValidAndPinTheNewestStableApiVersion() {
        ShopifyShopConfig config = valid();

        new ShopifyRegistry(Map.of("store", config), null);

        assertThat(config.getApiVersion()).isEqualTo("2026-10");
        assertThat(config.endpoint()).isEqualTo("https://my-store.myshopify.com/admin/api/2026-10/graphql.json");
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(config.getMaxRetries()).isEqualTo(2);
        assertThat(config.getRetryDelay()).isEqualTo(Duration.ofSeconds(1));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(240));
        assertThat(config.getMaxSearchRecords()).isEqualTo(1000);
        assertThat(config.getStringVariableLimit()).isEqualTo(2000);
        assertThat(config.toString()).doesNotContain("shpat_s3cr3t");
    }

    @Test
    void theShopDomainMustBeAMyshopifyDomain() {
        refused(c -> c.setShopDomain(null), "shop-domain (<shop>.myshopify.com) is required");
        refused(c -> c.setShopDomain("shop.example.com"), "shop-domain must be the shop's permanent domain");
        refused(c -> c.setShopDomain("https://my-store.myshopify.com"), "shop-domain must be the shop's");
        refused(c -> c.setShopDomain("My-Store.myshopify.com"), "shop-domain must be the shop's");
    }

    @Test
    void theApiVersionMustBeAStableQuarter() {
        refused(c -> c.setApiVersion("2026-11"), "api-version must be a stable Admin API version");
        refused(c -> c.setApiVersion("unstable"), "api-version must be a stable Admin API version");
        refused(c -> c.setApiVersion("2026-01"), "api-version must be a stable Admin API version");
        refused(c -> c.setApiVersion("2025-10"), "api-version must be a stable Admin API version");
        ShopifyShopConfig older = valid();
        older.setApiVersion("2026-07");
        new ShopifyRegistry(Map.of("store", older), null);
        assertThat(older.endpoint()).endsWith("/admin/api/2026-07/graphql.json");
    }

    @Test
    void credentialsAreRequiredAndChecked() {
        refused(c -> c.setAccessToken(" "), "access-token (the Admin API access token of the app) is required");
        refused(c -> c.setAccessToken("shpat secret"), "access-token must consist of visible ASCII characters only");
        refused(c -> c.setWebhookSecret("s\u00e9cret"), "webhook-secret must consist of visible ASCII characters");
        refused(c -> c.setPreviousWebhookSecret("old"), "previous-webhook-secret is set without webhook-secret");
    }

    @Test
    void theBaseUrlMustBeHttpsExceptForLoopback() {
        refused(c -> c.setBaseUrl("http://proxy.example"), "base-url is not a valid absolute https URL");
        refused(c -> c.setBaseUrl("https://user:pw@proxy.example"), "base-url is not a valid absolute https URL");
        ShopifyShopConfig local = valid();
        local.setBaseUrl("http://127.0.0.1:8089/");
        new ShopifyRegistry(Map.of("store", local), null);
        assertThat(local.endpoint()).isEqualTo("http://127.0.0.1:8089/admin/api/2026-10/graphql.json");
    }

    @Test
    void limitsAndDurationsHaveBounds() {
        refused(c -> c.setMaxRetries(-1), "max-retries must be between 0 and 10, was -1");
        refused(c -> c.setMaxRetries(11), "max-retries must be between 0 and 10, was 11");
        refused(c -> c.setRequestTimeout(Duration.ZERO), "request-timeout must be a positive duration");
        refused(c -> c.setRetryDelay(Duration.ofSeconds(-1)), "retry-delay must be a positive duration");
        refused(c -> c.setStringVariableLimit(0), "string-variable-limit must be between 1 and 4000");
        refused(c -> c.setStringVariableLimit(4001), "string-variable-limit must be between 1 and 4000");
        refused(c -> c.setMaxSearchRecords(0), "max-search-records must be between 1 and 10000");
        refused(c -> c.setMaxSearchRecords(10_001), "max-search-records must be between 1 and 10000");
        refused(c -> c.setJobLockTime(Duration.ofDays(8)), "job-lock-time must be at most PT168H");
        ShopifyShopConfig edges = valid();
        edges.setStringVariableLimit(4000);
        edges.setMaxSearchRecords(10_000);
        edges.setMaxRetries(0);
        new ShopifyRegistry(Map.of("store", edges), null);
    }

    @Test
    void theTimeBudgetMustFitTheJobLock() {
        refused(
                c -> c.setMaxCallDuration(Duration.ofMinutes(6)),
                "max-call-duration PT6M is longer than the job lock time PT5M");
        refused(
                c -> c.setRequestTimeout(Duration.ofSeconds(100)),
                "one request can take up to PT5M20S, not below max-call-duration PT4M");
        ShopifyShopConfig raised = valid();
        raised.setJobLockTime(Duration.ofMinutes(10));
        raised.setMaxCallDuration(Duration.ofMinutes(9));
        raised.setRequestTimeout(Duration.ofSeconds(100));
        new ShopifyRegistry(Map.of("store", raised), null);
    }

    @Test
    void theRegistryValidatesNamesAndTheDefaultShopAndKeepsASnapshot() {
        assertThatThrownBy(() -> new ShopifyRegistry(Map.of(), null))
                .hasMessageStartingWith("No Shopify shop configured");
        assertThatThrownBy(() -> new ShopifyRegistry(Map.of("store", valid()), "other"))
                .hasMessage("The default Shopify shop 'other' is not configured; configured: [store]");
        Map<String, ShopifyShopConfig> two = new LinkedHashMap<>();
        two.put("a", valid());
        two.put("b", valid());
        ShopifyRegistry registry = new ShopifyRegistry(two, null);
        assertThatThrownBy(() -> registry.shop(null))
                .hasMessage("No 'shop' given and no default Shopify shop configured; configured shops: [a, b]");
        assertThatThrownBy(() -> registry.shop("c"))
                .hasMessage("Unknown Shopify shop (parameter 'shop'); configured: [a, b]");
        two.get("a").setAccessToken("changed later");
        assertThat(registry.shop("a").name()).isEqualTo("a");
        registry.close();
        registry.close();
        assertThatThrownBy(() -> registry.shop("a")).hasMessage("The Shopify shop registry is closed");
    }

    @Test
    void thePluginOwnsOnlyTheRegistryItCreated() {
        ShopifyPlugin plugin = new ShopifyPlugin();
        assertThatThrownBy(plugin::getRegistry).isInstanceOf(IllegalStateException.class);
        plugin.setShops(Map.of("store", valid()));
        plugin.preInit(null);
        ShopifyRegistry created = plugin.getRegistry();
        plugin.close();
        plugin.close(); // idempotent
        assertThatThrownBy(() -> created.shop(null)).hasMessage("The Shopify shop registry is closed");

        ShopifyRegistry shared = new ShopifyRegistry(Map.of("store", valid()), null);
        ShopifyPlugin borrowing = new ShopifyPlugin(shared);
        borrowing.preInit(null);
        borrowing.close();
        assertThat(shared.shop(null).name()).isEqualTo("store");
    }

    @Test
    void outsideAnEngineCommandThereIsNoCurrentRegistry() {
        assertThatThrownBy(ShopifyRegistry::current)
                .isInstanceOf(ShopifyException.class)
                .hasMessageContaining("must run inside a process engine command");
    }
}
