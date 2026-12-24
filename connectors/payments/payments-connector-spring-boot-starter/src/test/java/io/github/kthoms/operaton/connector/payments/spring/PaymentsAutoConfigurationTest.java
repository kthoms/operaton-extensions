/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.spring;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.payments.PaymentsConfig;
import io.github.kthoms.operaton.connector.payments.PaymentsPlugin;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.delegate.CancelDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.CaptureDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.CreateDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.RefundDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.StatusDelegate;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Property binding (one assertion per property), the switch, the conditional beans and the plugin in a real engine (TEST-11). */
class PaymentsAutoConfigurationTest {

    private static final String PREFIX = PaymentsProperties.PREFIX + ".";
    private static final String MOLLIE = PREFIX + "connections.shop.";

    static final WireMockServer WIREMOCK = new WireMockServer(
            WireMockConfiguration.wireMockConfig().dynamicPort().bindAddress("127.0.0.1"));

    static {
        WIREMOCK.start();
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    // throwaway test values
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
            .withPropertyValues(
                    MOLLIE + "test-base-url=http://127.0.0.1:" + WIREMOCK.port(),
                    MOLLIE + "provider=mollie",
                    MOLLIE + "api-key=test_throwawaykey0123456789",
                    MOLLIE + "allowed-return-urls[0]=https://shop.example.com/checkout");

    @Test
    void registersThePluginTheRegistryAndTheFiveDelegatesByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PaymentsPlugin.class).hasBean("paymentsPlugin");
            assertThat(context).hasSingleBean(PaymentsRegistry.class);
            assertThat(context)
                    .hasSingleBean(CreateDelegate.class)
                    .hasSingleBean(StatusDelegate.class)
                    .hasSingleBean(CaptureDelegate.class)
                    .hasSingleBean(CancelDelegate.class)
                    .hasSingleBean(RefundDelegate.class);
            assertThat(context.getBean(PaymentsProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(PaymentsPlugin.class).doesNotHaveBean(PaymentsRegistry.class);
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartupNamingTheProperty() {
        runner.withPropertyValues(PREFIX + "enabled=maybe")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled"));
    }

    @Test
    void withoutAnyConnectionTheApplicationDoesNotStart() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void anInvalidConnectionFailsTheStartupNamingTheProperty() {
        runner.withPropertyValues(MOLLIE + "max-retries=11")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("max-retries must be between 0 and 10"));
    }

    @Test
    void aUserBeanReplacesTheDefaultPlugin() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PaymentsPlugin.class);
            assertThat(context.getBean(PaymentsPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void everyPropertyBindsOntoTheConfiguration() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
                .withPropertyValues(
                        PREFIX + "default-connection=pay",
                        PREFIX + "string-variable-limit=3000",
                        PREFIX + "notification.enabled=false",
                        PREFIX + "notification.path=/hooks",
                        PREFIX + "connections.pay.provider=adyen",
                        PREFIX + "connections.pay.environment=live",
                        PREFIX + "connections.pay.api-key=throwaway-adyen-key",
                        PREFIX + "connections.pay.merchant-account=ShopECOM",
                        PREFIX + "connections.pay.adyen-url-prefix=abc123",
                        PREFIX + "connections.pay.hmac-key=00112233445566778899AABBCCDDEEFF",
                        PREFIX + "connections.pay.connect-timeout=2s",
                        PREFIX + "connections.pay.request-timeout=7s",
                        PREFIX + "connections.pay.max-call-duration=20s",
                        PREFIX + "connections.pay.max-operation-duration=40s",
                        PREFIX + "connections.pay.max-retries=4",
                        PREFIX + "connections.pay.retry-delay=250ms",
                        PREFIX + "connections.pay.max-retry-wait=9s",
                        PREFIX + "connections.pay.max-response-bytes=2048",
                        PREFIX + "connections.pay.notification-max-concurrent=3",
                        PREFIX + "connections.pay.notification-max-per-minute=77",
                        PREFIX + "connections.pay.allowed-return-urls[0]=https://shop.example.com/a",
                        PREFIX + "connections.pay.allowed-return-urls[1]=https://shop.example.com/b",
                        PREFIX + "connections.pay.message-name=pay-message",
                        PREFIX + "connections.pay.correlation-variable=orderRef",
                        PREFIX + "connections.pay.test-base-url=http://127.0.0.1:9999")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PaymentsProperties properties = context.getBean(PaymentsProperties.class);
                    assertThat(properties.getDefaultConnection()).isEqualTo("pay");
                    assertThat(properties.getStringVariableLimit()).isEqualTo(3000);
                    assertThat(properties.getNotification().isEnabled()).isFalse();
                    assertThat(properties.getNotification().getPath()).isEqualTo("/hooks");
                    PaymentsRegistry registry = context.getBean(PaymentsRegistry.class);
                    assertThat(registry.stringVariableLimit()).isEqualTo(3000);
                    PaymentsConfig c = registry.connection("pay").config();
                    assertThat(c.getProvider()).isEqualTo(PaymentsConfig.Provider.ADYEN);
                    assertThat(c.getEnvironment()).isEqualTo(PaymentsConfig.Environment.LIVE);
                    assertThat(c.getApiKey()).isEqualTo("throwaway-adyen-key");
                    assertThat(c.getMerchantAccount()).isEqualTo("ShopECOM");
                    assertThat(c.getAdyenUrlPrefix()).isEqualTo("abc123");
                    assertThat(c.getHmacKey()).isEqualTo("00112233445566778899AABBCCDDEEFF");
                    assertThat(c.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(c.getRequestTimeout()).isEqualTo(Duration.ofSeconds(7));
                    assertThat(c.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(c.getMaxOperationDuration()).isEqualTo(Duration.ofSeconds(40));
                    assertThat(c.getMaxRetries()).isEqualTo(4);
                    assertThat(c.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(c.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(9));
                    assertThat(c.getMaxResponseBytes()).isEqualTo(2048);
                    assertThat(c.getNotificationMaxConcurrent()).isEqualTo(3);
                    assertThat(c.getNotificationMaxPerMinute()).isEqualTo(77);
                    assertThat(c.getAllowedReturnUrls())
                            .containsExactly("https://shop.example.com/a", "https://shop.example.com/b");
                    assertThat(c.getMessageName()).isEqualTo("pay-message");
                    assertThat(c.getCorrelationVariable()).isEqualTo("orderRef");
                    assertThat(c.getTestBaseUrl()).isEqualTo("http://127.0.0.1:9999");
                });
    }

    @Test
    void thePaypalAndMollieSettingsBind() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
                .withPropertyValues(
                        PREFIX + "connections.pp.provider=paypal",
                        PREFIX + "connections.pp.client-id=throwaway-id",
                        PREFIX + "connections.pp.client-secret=throwaway-secret",
                        PREFIX + "connections.pp.webhook-id=WH-1",
                        PREFIX + "connections.mo.provider=mollie",
                        PREFIX + "connections.mo.api-key=test_throwawaykey0123456789",
                        PREFIX + "connections.mo.notification-url=https://shop.example.com/hook")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    PaymentsRegistry registry = context.getBean(PaymentsRegistry.class);
                    assertThat(registry.connection("pp").config().getClientId()).isEqualTo("throwaway-id");
                    assertThat(registry.connection("pp").config().getClientSecret())
                            .isEqualTo("throwaway-secret");
                    assertThat(registry.connection("pp").config().getWebhookId())
                            .isEqualTo("WH-1");
                    assertThat(registry.connection("mo").config().getNotificationUrl())
                            .isEqualTo("https://shop.example.com/hook");
                });
    }

    @Test
    void theNotificationEndpointIsOffByDefaultAndOptedInWithNotificationEnabledInAServletApplication() {
        WebApplicationContextRunner web = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
                .withPropertyValues(
                        MOLLIE + "provider=mollie",
                        MOLLIE + "api-key=test_throwawaykey0123456789",
                        MOLLIE + "allowed-return-urls[0]=https://shop.example.com/checkout");
        web.run(context -> assertThat(context).doesNotHaveBean(PaymentsNotificationController.class));
        web.withPropertyValues(PREFIX + "notification.enabled=true")
                .run(context -> assertThat(context).hasSingleBean(PaymentsNotificationController.class));
        runner.withPropertyValues(PREFIX + "notification.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(PaymentsNotificationController.class));
    }

    @Test
    void aNotificationPathThatIsNoPlainAbsolutePathStopsTheStartupNamingTheProperty() {
        WebApplicationContextRunner web = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
                .withPropertyValues(
                        MOLLIE + "provider=mollie",
                        MOLLIE + "api-key=test_throwawaykey0123456789",
                        MOLLIE + "allowed-return-urls[0]=https://shop.example.com/checkout",
                        PREFIX + "notification.enabled=true");
        for (String bad : new String[] {
            "hooks",
            "/hooks/",
            "/hooks/*",
            "/**",
            "/hooks/{x}",
            "/${x}",
            "/hooks?x=1",
            "/ho oks",
            "",
            "/",
            "/a//b",
            "/a/../b",
            "/..",
            "/a/./b"
        }) {
            web.withPropertyValues(PREFIX + "notification.path=" + bad)
                    .run(context -> assertThat(context)
                            .as("path '" + bad + "'")
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining(PREFIX + "notification.path"));
        }
        web.withPropertyValues(PREFIX + "notification.path=/pay-hooks/v1.0")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void theAutoConfiguredPluginRunsARealCreateCallInAnEngine() {
        runner.run(context -> {
            PaymentsPlugin plugin = context.getBean(PaymentsPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("payments-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                assertThat(plugin.notificationHandler()).isPresent();
                WIREMOCK.stubFor(post(urlEqualTo("/v2/payments"))
                        .willReturn(aResponse()
                                .withStatus(201)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"resource\":\"payment\",\"id\":\"tr_SMOKE1\",\"status\":\"open\","
                                        + "\"amount\":{\"value\":\"12.50\",\"currency\":\"EUR\"},"
                                        + "\"_links\":{\"checkout\":{\"href\":"
                                        + "\"https://www.mollie.com/checkout/select-method/SMOKE1\","
                                        + "\"type\":\"text/html\"}}}")));
                BpmnModelInstance model = Bpmn.createExecutableProcess("pluginSmoke")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .serviceTask("create")
                        .operatonClass(CreateDelegate.class.getName())
                        .operatonInputParameter("connection", "shop")
                        .operatonInputParameter("reference", "SMOKE1")
                        .operatonInputParameter("amount", "12.50")
                        .operatonInputParameter("currency", "EUR")
                        .operatonInputParameter("returnUrl", "https://shop.example.com/checkout/return")
                        .operatonInputParameter("description", "Smoke")
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("pluginSmoke.bpmn", model)
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("pluginSmoke")
                        .getId();
                assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count())
                        .isEqualTo(1);
                WIREMOCK.verify(1, postRequestedFor(urlEqualTo("/v2/payments")));
                var variables = engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instanceId)
                        .list();
                assertThat(variables)
                        .filteredOn(v -> v.getName().equals("paymentId"))
                        .extracting(v -> v.getValue())
                        .containsExactly("tr_SMOKE1");
                assertThat(variables)
                        .filteredOn(v -> v.getName().equals("paymentStatus"))
                        .extracting(v -> v.getValue())
                        .containsExactly("CREATED");
            } finally {
                engine.close();
            }
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {
        static final PaymentsPlugin PLUGIN = new PaymentsPlugin();

        @Bean
        PaymentsPlugin userPlugin() {
            return PLUGIN;
        }
    }
}
