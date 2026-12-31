/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.shopify.ShopifyPlugin;
import io.github.kthoms.operaton.connector.shopify.ShopifyRegistry;
import io.github.kthoms.operaton.connector.shopify.ShopifyShopConfig;
import io.github.kthoms.operaton.connector.shopify.delegate.ShopifyDelegate;
import io.github.kthoms.operaton.connector.shopify.delegate.ShopifyWebhookDelegate;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Property binding, the switch, the conditional beans and the auto-configured plugin in a real engine (TEST-11). */
class ShopifyAutoConfigurationTest {

    private static final String PREFIX = ShopifyProperties.PREFIX + ".";
    private static final String SHOP = PREFIX + "shops.store.";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ShopifyAutoConfiguration.class));

    private final ApplicationContextRunner configured = runner.withPropertyValues(
            SHOP + "shop-domain=my-store.myshopify.com",
            SHOP + "access-token=shpat_s3cr3t",
            SHOP + "webhook-secret=whsec-s3cr3t");

    @Test
    void bindsEveryPropertyAndRegistersThePluginAndTheDelegates() {
        runner.withPropertyValues(
                        PREFIX + "default-shop=store",
                        SHOP + "shop-domain=my-store.myshopify.com",
                        SHOP + "api-version=2026-07",
                        SHOP + "access-token=shpat_s3cr3t",
                        SHOP + "webhook-secret=whsec-new",
                        SHOP + "previous-webhook-secret=whsec-old",
                        SHOP + "base-url=https://proxy.example/",
                        SHOP + "connect-timeout=5s",
                        SHOP + "request-timeout=15s",
                        SHOP + "max-retries=3",
                        SHOP + "retry-delay=2s",
                        SHOP + "max-retry-wait=8s",
                        SHOP + "max-call-duration=235s",
                        SHOP + "job-lock-time=PT6M",
                        SHOP + "retry-unsafe-operations=true",
                        SHOP + "max-search-records=500",
                        SHOP + "string-variable-limit=4000",
                        PREFIX + "shops.outlet.shop-domain=my-outlet.myshopify.com",
                        PREFIX + "shops.outlet.access-token=shpat_other")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(ShopifyPlugin.class)
                            .hasBean("shopifyDelegate")
                            .hasBean("shopifyWebhookDelegate");
                    assertThat(context.getBean("shopifyWebhookDelegate")).isInstanceOf(ShopifyWebhookDelegate.class);
                    assertThat(context.getBean("shopifyDelegate")).isExactlyInstanceOf(ShopifyDelegate.class);
                    ShopifyRegistry registry = context.getBean(ShopifyRegistry.class);
                    assertThat(registry.names()).containsExactly("store", "outlet");
                    assertThat(registry.shop(null).name()).isEqualTo("store");
                    ShopifyShopConfig store =
                            context.getBean(ShopifyProperties.class).getShops().get("store");
                    assertThat(store.getShopDomain()).isEqualTo("my-store.myshopify.com");
                    assertThat(store.getApiVersion()).isEqualTo("2026-07");
                    assertThat(store.getAccessToken()).isEqualTo("shpat_s3cr3t");
                    assertThat(store.getWebhookSecret()).isEqualTo("whsec-new");
                    assertThat(store.getPreviousWebhookSecret()).isEqualTo("whsec-old");
                    assertThat(store.getBaseUrl()).isEqualTo("https://proxy.example");
                    assertThat(store.getConnectTimeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(store.getRequestTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(store.getMaxRetries()).isEqualTo(3);
                    assertThat(store.getRetryDelay()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(store.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(8));
                    assertThat(store.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(235));
                    assertThat(store.getJobLockTime()).isEqualTo(Duration.ofMinutes(6));
                    assertThat(store.isRetryUnsafeOperations()).isTrue();
                    assertThat(store.getMaxSearchRecords()).isEqualTo(500);
                    assertThat(store.getStringVariableLimit()).isEqualTo(4000);
                    ShopifyShopConfig outlet =
                            context.getBean(ShopifyProperties.class).getShops().get("outlet");
                    assertThat(outlet.getApiVersion()).isEqualTo("2026-10");
                    assertThat(outlet.getStringVariableLimit()).isEqualTo(2000);
                    assertThat(store.toString()).doesNotContain("s3cr3t").doesNotContain("whsec");
                });
    }

    @Test
    void closingTheApplicationContextClosesTheRegistryAndAnOwningPlugin() {
        ShopifyRegistry[] seen = new ShopifyRegistry[1];
        configured.run(context -> seen[0] = context.getBean(ShopifyRegistry.class));
        assertThatThrownBy(() -> seen[0].shop(null)).hasMessage("The Shopify shop registry is closed");

        // a plugin that built its own registry is closed by Spring as an AutoCloseable bean: nobody else calls close()
        ShopifyShopConfig shop = new ShopifyShopConfig();
        shop.setShopDomain("my-store.myshopify.com");
        shop.setAccessToken("shpat_s3cr3t");
        ShopifyPlugin plugin = new ShopifyPlugin();
        plugin.setShops(Map.of("store", shop));
        plugin.preInit(null);
        ShopifyRegistry owned = plugin.getRegistry();
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.registerBean("shopifyPlugin", ShopifyPlugin.class, () -> plugin);
            context.refresh();
            assertThat(owned.shop(null).name()).isEqualTo("store");
        }
        assertThatThrownBy(() -> owned.shop(null)).hasMessage("The Shopify shop registry is closed");
    }

    @Test
    void refusesToStartWithoutShops() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Shopify shop configured"));
    }

    @Test
    void refusesToStartWithAnInvalidShop() {
        runner.withPropertyValues(SHOP + "shop-domain=my-store.myshopify.com")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("access-token (the Admin API access token of the app) is required"));
        configured
                .withPropertyValues(SHOP + "string-variable-limit=4001")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000"));
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ShopifyPlugin.class).doesNotHaveBean(ShopifyRegistry.class);
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        configured.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ShopifyPlugin.class);
            assertThat(context.getBean(ShopifyPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginGivesTheWebhookDelegateItsShopInAnEngine() {
        configured.run(context -> {
            ShopifyPlugin plugin = context.getBean(ShopifyPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("shopify-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                BpmnModelInstance model = Bpmn.createExecutableProcess("verify")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .serviceTask("verifyWebhook")
                        .operatonClass(ShopifyWebhookDelegate.class.getName())
                        .operatonInputParameter("body", "${body}")
                        .operatonInputParameter("hmac", "${hmac}")
                        .userTask("wait")
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("verify.bpmn", model)
                        .deploy();
                String body = "{\"id\":1,\"admin_graphql_api_id\":\"gid://shopify/Order/1\"}";
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("verify", Map.of("body", body, "hmac", sign(body)))
                        .getId();
                assertThat(engine.getRuntimeService().getVariable(instanceId, "shopifyWebhookValid"))
                        .isEqualTo(true);
                assertThat(engine.getRuntimeService().getVariable(instanceId, "shopifyWebhookResourceId"))
                        .isEqualTo("gid://shopify/Order/1");
            } finally {
                engine.close();
            }
        });
    }

    private static String sign(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("whsec-s3cr3t".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final ShopifyPlugin PLUGIN = new ShopifyPlugin();

        @Bean
        ShopifyPlugin shopifyPlugin() {
            return PLUGIN;
        }
    }
}
