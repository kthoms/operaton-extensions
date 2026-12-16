/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The edge of the assumed answer bound of the Slack and Mattermost APIs on an engine without Spin: 1024 characters of
 * metadata plus 6 per character sent. A text of 10 characters bounds the answer at 1084: a limit of 1084 sends, one
 * below is refused before the request.
 */
class ChatApiBoundWithoutSpinTest {

    private static final int BOUND = 1024 + 6 * 10;

    static final WireMockServer WIREMOCK = start();

    private final ArrayList<ProcessEngine> engines = new ArrayList<>();

    private static WireMockServer start() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    @AfterAll
    static void stop() {
        WIREMOCK.stop();
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(post("/api/chat.postMessage")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\"}")));
        WIREMOCK.stubFor(
                post("/api/v4/posts")
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"id\":\"postid00000000000000000001\",\"channel_id\":\"abcdefghij0123456789klmnop\"}")));
    }

    @AfterEach
    void closeEngines() {
        engines.forEach(ProcessEngine::close);
    }

    private ProcessEngine engine(String provider, int limit) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider(provider);
        config.setBaseUrl("http://localhost:" + WIREMOCK.port());
        config.setToken("test-token-0000");
        config.setDefaultChannel(provider.equals("slack-api") ? "C0123456789" : "abcdefghij0123456789klmnop");
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        ChatConnectorPlugin chat = new ChatConnectorPlugin();
        chat.setChannels(Map.of("api", config));
        chat.setStringVariableLimit(limit);
        String name = "chat-api-bound-" + provider + "-" + limit;
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), chat)); // no Spin
        ProcessEngine built = configuration.buildProcessEngine();
        engines.add(built);
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/chat-api-delegate.bpmn")
                .deploy();
        return built;
    }

    @ParameterizedTest(name = "{0}, limit {1}: {2}")
    @CsvSource({
        "slack-api, 1084, sent",
        "slack-api, 1083, refused",
        "mattermost-api, 1084, sent",
        "mattermost-api, 1083, refused"
    })
    void theLimitEqualToTheBoundSendsAndOneBelowIsRefusedBeforeTheRequest(String provider, int limit, String outcome) {
        ProcessEngine engine = engine(provider, limit);

        if (outcome.equals("sent")) {
            var instance = engine.getRuntimeService().startProcessInstanceByKey("chat-api-delegate");
            assertThat(WIREMOCK.getAllServeEvents())
                    .as("limit = bound: the request is made")
                    .hasSize(1);
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "chatOk"))
                    .isEqualTo(true);
        } else {
            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("chat-api-delegate"))
                    .hasStackTraceContaining("Refused the Chat operation 'chat-send' before the call")
                    .hasStackTraceContaining("may hold a text of " + BOUND + " characters")
                    .hasStackTraceContaining("string-variable-limit is only " + (BOUND - 1));
            assertThat(WIREMOCK.getAllServeEvents())
                    .as("limit = bound - 1: no request")
                    .isEmpty();
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }
}
