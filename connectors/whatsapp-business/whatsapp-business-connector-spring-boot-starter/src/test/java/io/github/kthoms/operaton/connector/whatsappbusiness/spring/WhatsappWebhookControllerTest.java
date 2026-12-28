/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.spring;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessConfig;
import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessPlugin;
import io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappWebhookHandler;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The servlet endpoint over a real engine: raw body, signature header, handshake parameters, size cap. */
class WhatsappWebhookControllerTest {

    // throwaway test values
    private static final String SECRET = "test-app-secret";
    private static final String VERIFY = "test-verify-token";
    private static final String PATH = "/hook";

    private ProcessEngine engine;
    private WhatsappBusinessPlugin plugin;
    private MockMvc mvc;

    @BeforeEach
    void start() {
        WhatsappBusinessConfig config = new WhatsappBusinessConfig();
        config.setAccessToken("test-token");
        config.setPhoneNumberId("123456");
        config.setAppSecret(SECRET);
        config.setWebhookVerifyToken(VERIFY);
        plugin = new WhatsappBusinessPlugin();
        plugin.setConfig(config);
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("wa-controller-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "wait.bpmn",
                        Bpmn.createExecutableProcess("wait")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .intermediateCatchEvent()
                                .message("whatsappReply")
                                .endEvent()
                                .done())
                .deploy();
        mvc = MockMvcBuilders.standaloneSetup(new WhatsappWebhookController(plugin))
                .addPlaceholderValue("operaton.extensions.connector.whatsapp-business.webhook.path", PATH)
                .build();
    }

    @AfterEach
    void stop() {
        engine.close();
    }

    private static String sign(byte[] body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    }

    @Test
    void handshakeEchoesTheChallengeAsPlainText() throws Exception {
        mvc.perform(get(PATH)
                        .param("hub.mode", "subscribe")
                        .param("hub.verify_token", VERIFY)
                        .param("hub.challenge", "1158201444"))
                .andExpect(status().isOk())
                .andExpect(content().string("1158201444"))
                .andExpect(content().contentTypeCompatibleWith("text/plain"));
        mvc.perform(get(PATH)
                        .param("hub.mode", "subscribe")
                        .param("hub.verify_token", "wrong")
                        .param("hub.challenge", "1"))
                .andExpect(status().isForbidden());
        mvc.perform(get(PATH)).andExpect(status().isForbidden());
    }

    @Test
    void signedDeliveryIsHandledAndTheSignatureIsCheckedOverTheRawBytes() throws Exception {
        byte[] body = ("{\"object\":\"whatsapp_business_account\",\"entry\":[]}").getBytes(StandardCharsets.UTF_8);
        mvc.perform(post(PATH)
                        .header(WhatsappWebhookHandler.SIGNATURE_HEADER, sign(body))
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(content().string("EVENT_RECEIVED"));
        mvc.perform(post(PATH).contentType("application/json").content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH)
                        .header(WhatsappWebhookHandler.SIGNATURE_HEADER, sign(body))
                        .contentType("application/x-www-form-urlencoded")
                        .content(body))
                .andExpect(status().isOk());
    }

    @Test
    void aBodyOneByteOverTheCapIsRefusedWithoutReadingItAll() throws Exception {
        byte[] over = new byte[WhatsappWebhookHandler.MAX_BODY_BYTES + 1];
        Arrays.fill(over, (byte) 'x');
        mvc.perform(post(PATH)
                        .header(WhatsappWebhookHandler.SIGNATURE_HEADER, sign(over))
                        .content(over))
                .andExpect(status().is(413));
    }

    /** SEC S3: a declared Content-Length above the cap is refused before the body is read. */
    @Test
    void aDeclaredLengthOverTheCapIsRefusedBeforeReadingTheBody() throws Exception {
        org.springframework.mock.web.MockHttpServletRequest request =
                new org.springframework.mock.web.MockHttpServletRequest("POST", PATH) {
                    @Override
                    public jakarta.servlet.ServletInputStream getInputStream() {
                        throw new AssertionError("the body must not be read");
                    }

                    @Override
                    public long getContentLengthLong() {
                        return WhatsappWebhookHandler.MAX_BODY_BYTES + 1L;
                    }
                };
        request.addHeader(WhatsappWebhookHandler.SIGNATURE_HEADER, "sha256=00");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(
                                org.springframework.http.HttpMethod.POST, PATH)
                        .with(r -> request))
                .andExpect(status().is(413));
    }

    @Test
    void anEndpointWhoseEngineIsNotBuiltYetAnswers503SoThatMetaRetries() throws Exception {
        WhatsappBusinessPlugin unready = new WhatsappBusinessPlugin();
        MockMvc notReady = MockMvcBuilders.standaloneSetup(new WhatsappWebhookController(unready))
                .addPlaceholderValue("operaton.extensions.connector.whatsapp-business.webhook.path", PATH)
                .build();
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);

        notReady.perform(get(PATH).param("hub.mode", "subscribe").param("hub.verify_token", VERIFY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string("not ready, retry"));
        notReady.perform(post(PATH)
                        .header(WhatsappWebhookHandler.SIGNATURE_HEADER, sign(body))
                        .content(body))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string("not ready, retry"));
    }
}
