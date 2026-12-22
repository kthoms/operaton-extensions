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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The ids the delegate returns are provider values (the Slack {@code ts} and answered channel, the Mattermost post
 * id) or the configured {@code default-channel}, and only a channel or thread id equal to the process input is stored
 * unconverted (CFG-9): everything else goes through {@code LongText}, so a value over the string-variable-limit is a
 * JSON object value with Spin, and the post is refused before the request without it.
 */
class ChatProviderIdsTest {

    static final WireMockServer WIREMOCK = start();

    private final ArrayList<ProcessEngine> engines = new ArrayList<>();

    private static WireMockServer start() {
        WireMockServer server =
                new WireMockServer(wireMockConfig().dynamicPort().globalTemplating(true));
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
    }

    @AfterEach
    void closeEngines() {
        engines.forEach(ProcessEngine::close);
    }

    private ProcessEngine engine(String provider, String defaultChannel, int limit, boolean spin) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider(provider);
        if (provider.endsWith("-webhook")) {
            config.setWebhookUrl("http://localhost:" + WIREMOCK.port() + "/hook");
        } else {
            config.setBaseUrl("http://localhost:" + WIREMOCK.port());
            config.setToken("test-token-0000");
        }
        config.setDefaultChannel(defaultChannel);
        config.setConnectTimeout(Duration.ofSeconds(5));
        config.setRequestTimeout(Duration.ofSeconds(5));
        ChatConnectorPlugin chat = new ChatConnectorPlugin();
        chat.setChannels(Map.of("api", config));
        chat.setStringVariableLimit(limit);
        String name = "chat-provider-ids-" + provider + "-" + limit + "-" + spin + "-" + System.nanoTime();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(
                spin
                        ? List.of(new ConnectProcessEnginePlugin(), new SpinProcessEnginePlugin(), chat)
                        : List.of(new ConnectProcessEnginePlugin(), chat));
        ProcessEngine built = configuration.buildProcessEngine();
        engines.add(built);
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/chat-ids-delegate.bpmn")
                .deploy();
        return built;
    }

    private static Map<String, Object> vars(String channel, String thread) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("channelName", channel);
        variables.put("threadName", thread);
        return variables;
    }

    private static TypedValue typed(ProcessEngine engine, String instanceId, String variable) {
        return engine.getRuntimeService().getVariableTyped(instanceId, variable);
    }

    private static void assertJsonObjectValue(TypedValue value, String expected) {
        assertThat(value).isInstanceOf(ObjectValue.class);
        assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
        assertThat(value.getValue()).isEqualTo(expected);
    }

    @Test
    void theSlackTimestampAndAnsweredChannelOverTheLimitAreJsonObjectValuesThatReadBackTheSame() {
        WIREMOCK.stubFor(post("/api/chat.postMessage")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\"}")));
        ProcessEngine engine = engine("slack-api", "C0123456789", 10, true);

        // the channel input (10 characters) fits the limit 10; the answered channel (11) and the ts (17) do not
        var instance =
                engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", vars("C012345678", null));

        assertJsonObjectValue(typed(engine, instance.getId(), "chatMessageId"), "1700000000.000100");
        assertJsonObjectValue(typed(engine, instance.getId(), "chatThreadId"), "1700000000.000100");
        assertJsonObjectValue(typed(engine, instance.getId(), "chatChannel"), "C0123456789");
    }

    @Test
    void theMattermostPostIdAndAnsweredChannelOverTheLimitAreJsonObjectValues() {
        WIREMOCK.stubFor(
                post("/api/v4/posts")
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"id\":\"postid00000000000000000001\",\"root_id\":\"rootid00000000000000000001\",\"channel_id\":\"abcdefghij0123456789klmnop\"}")));
        ProcessEngine engine = engine("mattermost-api", "abcdefghij0123456789klmnop", 10, true);

        var instance = engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", vars(null, null));

        assertJsonObjectValue(typed(engine, instance.getId(), "chatMessageId"), "postid00000000000000000001");
        assertJsonObjectValue(typed(engine, instance.getId(), "chatThreadId"), "rootid00000000000000000001");
        assertJsonObjectValue(typed(engine, instance.getId(), "chatChannel"), "abcdefghij0123456789klmnop");
    }

    @Test
    void aChannelAndThreadIdExactlyAtALimitBelow255AreAcceptedAndStoredAsTheyAre() {
        // the answer echoes the channel of the request, so the result channel equals the input: not converted
        WIREMOCK.stubFor(
                post("/api/chat.postMessage")
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withHeader("Content-Type", "application/json")
                                        .withBody(
                                                "{\"ok\":true,\"channel\":\"{{jsonPath request.body '$.channel'}}\",\"ts\":\"1700000000.000100\"}")));
        ProcessEngine engine = engine("slack-api", "C0123456789", 100, true);
        String id = "C".repeat(100);

        var instance = engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", vars(id, id));

        TypedValue channel = typed(engine, instance.getId(), "chatChannel");
        assertThat(channel).isInstanceOf(StringValue.class);
        assertThat(channel.getValue()).isEqualTo(id);
        TypedValue thread = typed(engine, instance.getId(), "chatThreadId");
        assertThat(thread).isInstanceOf(StringValue.class);
        assertThat(thread.getValue()).isEqualTo(id);
        assertThat(typed(engine, instance.getId(), "chatMessageId")).isInstanceOf(StringValue.class);
    }

    @ParameterizedTest(name = "default channel of 300 characters, limit {0}: {1}")
    @CsvSource({"300, sent", "299, refused"})
    void aDefaultChannelLongerThanTheLimitIsRefusedBeforeTheRequestWithoutSpin(int limit, String outcome) {
        WIREMOCK.stubFor(post("/hook").willReturn(aResponse().withStatus(200).withBody("ok")));
        String defaultChannel = "d".repeat(300);
        ProcessEngine engine = engine("slack-webhook", defaultChannel, limit, false);

        if (outcome.equals("sent")) {
            var instance = engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", vars(null, null));
            assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "chatChannel"))
                    .isEqualTo(defaultChannel);
        } else {
            assertThatThrownBy(() ->
                            engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", vars(null, null)))
                    .hasStackTraceContaining("Refused the Chat operation 'chat-send' before the call")
                    .hasStackTraceContaining("may hold a text of 300 characters")
                    .hasStackTraceContaining("string-variable-limit is only 299");
            assertThat(WIREMOCK.getAllServeEvents()).as("no request").isEmpty();
        }
    }

    @Test
    void aDefaultChannelOverTheLimitIsAJsonObjectValueWithSpin() {
        WIREMOCK.stubFor(post("/hook").willReturn(aResponse().withStatus(200).withBody("ok")));
        String defaultChannel = "d".repeat(300);
        ProcessEngine engine = engine("slack-webhook", defaultChannel, 299, true);

        var instance = engine.getRuntimeService().startProcessInstanceByKey("chat-ids-delegate", vars(null, null));

        assertJsonObjectValue(typed(engine, instance.getId(), "chatChannel"), defaultChannel);
    }
}
