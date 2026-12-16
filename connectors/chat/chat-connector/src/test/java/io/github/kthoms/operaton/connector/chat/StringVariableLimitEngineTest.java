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
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON): the delegate stores {@code chatResponseBody} as
 * a String variable up to the limit, the default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) or a raised
 * 4000 (the other databases), and as a JSON object value that reads back as the same String above it; the connector's
 * mapped result is cut to the limit; a limit outside 1 to 4000 stops the engine at startup.
 */
class StringVariableLimitEngineTest {

    static final WireMockServer WIREMOCK = start();

    static final ProcessEngine DEFAULT_LIMIT = engine("chat-limit-default", null);
    static final ProcessEngine RAISED_LIMIT = engine("chat-limit-raised", 4000);

    private static WireMockServer start() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    private static ProcessEngine engine(String name, Integer limit) {
        ChatChannelConfig generic = new ChatChannelConfig();
        generic.setProvider("generic-webhook");
        generic.setWebhookUrl("http://localhost:" + WIREMOCK.port() + "/relay/messages");
        generic.setConnectTimeout(Duration.ofSeconds(5));
        generic.setRequestTimeout(Duration.ofSeconds(5));
        ChatConnectorPlugin chat = new ChatConnectorPlugin();
        chat.setChannels(Map.of("generic", generic));
        if (limit != null) {
            chat.setStringVariableLimit(limit);
        }
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(
                List.of(new ConnectProcessEnginePlugin(), new SpinProcessEnginePlugin(), chat));
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/chat-generic-delegate.bpmn")
                .addClasspathResource("bpmn/chat-generic-connector.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        WIREMOCK.stop();
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
    }

    @ParameterizedTest(name = "limit {0}: a body of {1} characters")
    @CsvSource({"default, 2000", "default, 2001", "raised, 4000", "raised, 4001"})
    void theDelegatesResponseBodyIsAStringUpToTheLimitAndAJsonObjectValueAboveItThatReadsBackTheSame(
            String engineName, int length) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        int limit = "default".equals(engineName) ? 2000 : 4000;
        String body = "b".repeat(length);
        WIREMOCK.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(200).withBody(body)));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("chat-generic-delegate");

        TypedValue value = engine.getRuntimeService().getVariableTyped(instance.getId(), "chatResponseBody");
        assertThat(value.getValue()).isEqualTo(body);
        if (length <= limit) {
            assertThat(value).isInstanceOf(StringValue.class);
        } else {
            assertThat(value).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
        }
    }

    @ParameterizedTest(name = "limit {0}: a body of {1} characters is mapped with {2}")
    @CsvSource({"default, 2000, 2000", "default, 2001, 2000", "raised, 4000, 4000", "raised, 4001, 4000"})
    void theConnectorsMappedResponseBodyIsStillCutToTheLimit(String engineName, int length, int mapped) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        String body = "b".repeat(length);
        WIREMOCK.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(200).withBody(body)));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("chat-generic-connector");

        TypedValue value = engine.getRuntimeService().getVariableTyped(instance.getId(), "mappedBody");
        assertThat(value).isInstanceOf(StringValue.class);
        assertThat((String) value.getValue()).isEqualTo(body.substring(0, mapped));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        assertThatThrownBy(() -> engine("chat-limit-invalid-" + Math.abs(limit), limit))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }
}
