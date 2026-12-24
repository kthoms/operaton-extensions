/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.spring;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.payments.PaymentsPlugin;
import io.github.kthoms.operaton.connector.payments.inbound.PaymentsNotificationHandler;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The notification controller in front of a real engine and a stub Mollie: 200, 404, 413 and 503. */
class PaymentsNotificationEndpointTest {

    private static final String PREFIX = PaymentsProperties.PREFIX + ".";
    private static final String PATH = "/operaton-payments/notifications/";

    private static WireMockServer mollie;

    @BeforeAll
    static void startStub() {
        mollie = new WireMockServer(
                WireMockConfiguration.wireMockConfig().dynamicPort().bindAddress("127.0.0.1"));
        mollie.start();
    }

    @AfterAll
    static void stopStub() {
        mollie.stop();
    }

    // throwaway test values; "shop" has a notification URL, "plain" has none
    private WebApplicationContextRunner runner() {
        return new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(PaymentsAutoConfiguration.class))
                .withPropertyValues(
                        PREFIX + "notification.enabled=true",
                        PREFIX + "connections.shop.provider=mollie",
                        PREFIX + "connections.shop.api-key=test_throwawaykey0123456789",
                        PREFIX + "connections.shop.notification-url=https://shop.example.com/hook",
                        PREFIX + "connections.shop.test-base-url=http://127.0.0.1:" + mollie.port(),
                        PREFIX + "connections.shop.allowed-return-urls[0]=https://shop.example.com/checkout",
                        PREFIX + "connections.plain.provider=mollie",
                        PREFIX + "connections.plain.api-key=test_throwawaykey0123456789",
                        PREFIX + "connections.plain.test-base-url=http://127.0.0.1:" + mollie.port(),
                        PREFIX + "connections.plain.allowed-return-urls[0]=https://shop.example.com/checkout");
    }

    private static ProcessEngine build(PaymentsPlugin plugin) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("payments-endpoint-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration.buildProcessEngine();
    }

    private static MvcResult form(MockMvc mvc, String connection, String body) throws Exception {
        return mvc.perform(post(PATH + connection)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content(body.getBytes(StandardCharsets.UTF_8)))
                .andReturn();
    }

    @Test
    void aNotificationForANoWaitingOrderIsAcknowledgedWith200AfterFetchingThePayment() {
        mollie.stubFor(get(urlEqualTo("/v2/payments/tr_EP200"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"resource\":\"payment\",\"id\":\"tr_EP200\",\"status\":\"paid\","
                                + "\"metadata\":{\"reference\":\"EP200\"}}")));
        runner().run(context -> {
            PaymentsPlugin plugin = context.getBean(PaymentsPlugin.class);
            ProcessEngine engine = build(plugin);
            try {
                MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(PaymentsNotificationController.class))
                        .build();
                MvcResult result = form(mvc, "shop", "id=tr_EP200");
                assertThat(result.getResponse().getStatus()).isEqualTo(200);
                assertThat(result.getResponse().getContentAsString()).isEqualTo("ok");
                mollie.verify(1, getRequestedFor(urlEqualTo("/v2/payments/tr_EP200")));
            } finally {
                engine.close();
            }
        });
    }

    @Test
    void anUnknownConnectionAndAConnectionWithoutNotificationsAreBoth404WithoutNamingTheConnection() {
        runner().run(context -> {
            ProcessEngine engine = build(context.getBean(PaymentsPlugin.class));
            try {
                MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(PaymentsNotificationController.class))
                        .build();
                MvcResult unknown = form(mvc, "nosuchconnection", "id=tr_x");
                MvcResult unconfigured = form(mvc, "plain", "id=tr_x");
                assertThat(unknown.getResponse().getStatus()).isEqualTo(404);
                assertThat(unconfigured.getResponse().getStatus()).isEqualTo(404);
                assertThat(unknown.getResponse().getContentAsString()).doesNotContain("nosuchconnection");
                assertThat(unconfigured.getResponse().getContentAsString()).doesNotContain("plain");
            } finally {
                engine.close();
            }
        });
    }

    @Test
    void aBodyDeclaredOverOneMebibyteIsRefusedWith413BeforeItIsRead() {
        runner().run(context -> {
            ProcessEngine engine = build(context.getBean(PaymentsPlugin.class));
            try {
                MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(PaymentsNotificationController.class))
                        .build();
                byte[] body = new byte[PaymentsNotificationHandler.MAX_BODY_BYTES + 1];
                Arrays.fill(body, (byte) 'x');
                MvcResult result = mvc.perform(post(PATH + "shop")
                                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                .content(body))
                        .andReturn();
                assertThat(result.getResponse().getStatus()).isEqualTo(413);
            } finally {
                engine.close();
            }
        });
    }

    @Test
    void beforeTheEngineIsBuiltTheEndpointAnswers503SoTheProviderRetries() {
        runner().run(context -> {
            // the plugin bean exists but no engine was built with it: there is no handler yet
            assertThat(context.getBean(PaymentsPlugin.class).notificationHandler())
                    .isEmpty();
            MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(PaymentsNotificationController.class))
                    .build();
            assertThat(form(mvc, "shop", "id=tr_x").getResponse().getStatus()).isEqualTo(503);
        });
    }

    @Test
    void aNotificationWithABadSignatureIsAnswered401() {
        String adyen = PREFIX + "connections.pay.";
        runner().withPropertyValues(
                        adyen + "provider=adyen",
                        adyen + "api-key=test_throwawaykey0123456789",
                        adyen + "merchant-account=TestMerchant",
                        adyen + "hmac-key=00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF",
                        adyen + "test-base-url=http://127.0.0.1:" + mollie.port(),
                        adyen + "allowed-return-urls[0]=https://shop.example.com/checkout")
                .run(context -> {
                    ProcessEngine engine = build(context.getBean(PaymentsPlugin.class));
                    try {
                        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                                        context.getBean(PaymentsNotificationController.class))
                                .build();
                        String body = "{\"live\":\"false\",\"notificationItems\":[{\"NotificationRequestItem\":"
                                + "{\"pspReference\":\"853584712345678A\",\"merchantAccountCode\":\"TestMerchant\","
                                + "\"merchantReference\":\"order-1\",\"eventCode\":\"AUTHORISATION\",\"success\":\"true\","
                                + "\"amount\":{\"currency\":\"EUR\",\"value\":1000},"
                                + "\"additionalData\":{\"hmacSignature\":\"AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=\"}}}]}";
                        MvcResult result = mvc.perform(post(PATH + "pay")
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body.getBytes(StandardCharsets.UTF_8)))
                                .andReturn();
                        assertThat(result.getResponse().getStatus()).isEqualTo(401);
                    } finally {
                        engine.close();
                    }
                });
    }

    @Test
    void aNotificationAfterTheEngineWasClosedFailsLoudlyWhichTheServletContainerAnswersWith500() {
        runner().run(context -> {
            ProcessEngine engine = build(context.getBean(PaymentsPlugin.class));
            MockMvc mvc = MockMvcBuilders.standaloneSetup(context.getBean(PaymentsNotificationController.class))
                    .build();
            engine.close();
            // the controller lets the PaymentsException out: MockMvc rethrows it where a servlet container answers 500
            assertThatThrownBy(() -> form(mvc, "shop", "id=tr_x"))
                    .hasRootCauseInstanceOf(io.github.kthoms.operaton.connector.payments.PaymentsException.class)
                    .hasStackTraceContaining("which is closed")
                    .satisfies(e -> assertThat(rootMessage(e)).doesNotContain("connection 'shop'"));
        });
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getMessage();
    }
}
