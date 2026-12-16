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
 * The channel and the thread id are process-supplied: the delegate refuses, before the request, an id longer than 255
 * characters or than the string-variable-limit (CFG-9), and stores a result equal to the input unconverted. Provider
 * values and the default channel are converted: see {@link ChatProviderIdsTest}.
 */
class ChatIdsPassThroughTest {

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
        String name = "chat-ids-" + provider + "-" + limit + "-" + System.nanoTime();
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
                .addClasspathResource("bpmn/chat-ids-delegate.bpmn")
                .deploy();
        return built;
    }

    private static String ids(int length) {
        return "C".repeat(length);
    }

    private static Map<String, Object> vars(String channel, String thread) {
        Map<String, Object> variables = new java.util.HashMap<>();
        variables.put("channelName", channel);
        variables.put("threadName", thread);
        return variables;
    }

    @ParameterizedTest(name = "{0} of {1} characters, limit {2}: refused")
    @CsvSource({"channel, 256, 4000", "threadId, 256, 4000", "channel, 101, 100", "threadId, 101, 100"})
    void anIdOverTheBoundIsRefusedNamingTheInputBeforeTheRequest(String input, int length, int limit) {
        ProcessEngine engine = engine("slack-api", limit);
        Map<String, Object> variables =
                input.equals("channel") ? vars(ids(length), null) : vars("C0123456789", ids(length));

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", variables))
                .hasStackTraceContaining("chat-send: '" + input + "' has " + length + " characters");
        assertThat(WIREMOCK.getAllServeEvents()).as("no request").isEmpty();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @ParameterizedTest(name = "{0} of 255 characters sends and is stored as it is")
    @CsvSource({"channel", "threadId"})
    void anIdAtTheBoundIsSentAndTheResultIsStoredUnconverted(String input) {
        // no Spin: the thread id handed back is stored as it is; the answered channel (11 characters) is converted and
        // fits
        ProcessEngine engine = engine("slack-api", 4000);
        Map<String, Object> variables = input.equals("channel") ? vars(ids(255), null) : vars("C0123456789", ids(255));

        var instance = engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", variables);

        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "chatOk"))
                .isEqualTo(true);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "chatChannel"))
                .isEqualTo("C0123456789");
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "chatThreadId"))
                .isInstanceOf(String.class);
    }
}
