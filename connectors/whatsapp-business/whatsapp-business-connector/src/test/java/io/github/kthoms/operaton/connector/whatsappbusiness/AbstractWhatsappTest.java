/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * A real embedded engine (in-memory H2) with the plugin registered, and WireMock standing in for the Graph API. No
 * emulator of the WhatsApp Business Cloud API exists, so a protocol-level stub is used (TEST-6); the fixtures follow
 * the documented request and answer shapes. All values are throwaway test values.
 */
abstract class AbstractWhatsappTest {

    static final String ACCESS_TOKEN = "test-access-token-0000";
    static final String APP_SECRET = "test-app-secret-0000";
    static final String VERIFY_TOKEN = "test-verify-token-0000";
    static final String PHONE_NUMBER_ID = "106540352242922";
    static final String SEND_PATH = "/v21.0/" + PHONE_NUMBER_ID + "/messages";

    static WireMockServer wiremock;

    ProcessEngine engine;
    WhatsappBusinessPlugin plugin;

    @BeforeAll
    static void startWireMock() {
        wiremock = new WireMockServer(wireMockConfig().dynamicPort());
        wiremock.start();
    }

    @AfterAll
    static void stopWireMock() {
        wiremock.stop();
    }

    @BeforeEach
    void resetWireMock() {
        wiremock.resetAll();
    }

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
            engine = null;
        }
    }

    static WhatsappBusinessConfig config() {
        WhatsappBusinessConfig config = new WhatsappBusinessConfig();
        config.setAccessToken(ACCESS_TOKEN);
        config.setPhoneNumberId(PHONE_NUMBER_ID);
        config.setBusinessAccountId("102290129340398");
        config.setBaseUrl("http://localhost:" + wiremock.port());
        config.setAppSecret(APP_SECRET);
        config.setWebhookVerifyToken(VERIFY_TOKEN);
        return config;
    }

    void startEngine(WhatsappBusinessConfig config) {
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("whatsapp-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        plugin = new WhatsappBusinessPlugin();
        plugin.setConfig(config);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        engine = configuration.buildProcessEngine();
    }

    void deploy(String... resources) {
        for (String resource : resources) {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/" + resource)
                    .deploy();
        }
    }

    /** An accepted answer as documented for {@code POST /{phone-number-id}/messages}. */
    static MappingBuilder sendRequest() {
        return post(urlEqualTo(SEND_PATH));
    }

    static ResponseDefinitionBuilder accepted(String messageId, String waId) {
        return aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"messaging_product\":\"whatsapp\",\"contacts\":[{\"input\":\"" + waId + "\",\"wa_id\":\""
                        + waId + "\"}],\"messages\":[{\"id\":\"" + messageId + "\",\"message_status\":\"accepted\"}]}");
    }

    static ResponseDefinitionBuilder graphError(int status, int code, String message) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"error\":{\"message\":\"" + message + "\",\"type\":\"OAuthException\",\"code\":" + code
                        + ",\"fbtrace_id\":\"A1b2C3\"}}");
    }

    static String sign(byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(APP_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sign(String body) {
        return sign(body.getBytes(StandardCharsets.UTF_8));
    }
}
