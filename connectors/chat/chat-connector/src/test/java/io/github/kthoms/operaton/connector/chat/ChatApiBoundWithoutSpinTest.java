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
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The edge of the assumed answer bound of the Slack and Mattermost APIs on an engine without Spin: 1024 characters of
 * metadata plus 6 per character of the request body the adapter renders (the body, not the text: the Slack body
 * carries the text twice, as the fallback and in the blocks). A limit equal to the bound sends, one below is refused
 * before the request.
 */
class ChatApiBoundWithoutSpinTest {

    /** The bound of a post of the 10 character text of {@code chat-api-delegate.bpmn} through this provider. */
    private static int bound(String provider) {
        ChatChannelConfig config = new ChatChannelConfig();
        config.setProvider(provider);
        config.setBaseUrl("http://localhost:1");
        config.setToken("test-token-0000");
        config.setDefaultChannel(provider.equals("slack-api") ? "C0123456789" : "abcdefghij0123456789klmnop");
        int body = new ChatClient("bound", config)
                .requestBodyLength(ChatMessage.builder().text("tttttttttt").build());
        return 1024 + 6 * body;
    }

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
        return engine(provider, limit, "bpmn/chat-api-delegate.bpmn");
    }

    private ProcessEngine engine(String provider, int limit, String bpmn) {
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
        String name = "chat-api-bound-" + provider + "-" + limit + "-" + bpmn.length();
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
                .addClasspathResource(bpmn)
                .deploy();
        return built;
    }

    @ParameterizedTest(name = "{0}: the limit equal to the bound sends, one below is refused")
    @ValueSource(strings = {"slack-api", "mattermost-api"})
    void theLimitEqualToTheBoundSendsAndOneBelowIsRefusedBeforeTheRequest(String provider) {
        int bound = bound(provider);
        // the bound counts the request body, not the 10 characters of text: it is far above the old 1024 + 6 x 10
        assertThat(bound).isGreaterThan(1084);
        assertThat(bound).isLessThanOrEqualTo(4000);

        ProcessEngine sends = engine(provider, bound);
        var instance = sends.getRuntimeService().startProcessInstanceByKey("chat-api-delegate");
        assertThat(WIREMOCK.getAllServeEvents())
                .as("limit = bound: the request is made")
                .hasSize(1);
        assertThat(sends.getRuntimeService().getVariable(instance.getId(), "chatOk"))
                .isEqualTo(true);

        WIREMOCK.resetRequests();
        ProcessEngine refuses = engine(provider, bound - 1);
        assertThatThrownBy(() -> refuses.getRuntimeService().startProcessInstanceByKey("chat-api-delegate"))
                .hasStackTraceContaining("Refused the Chat operation 'chat-send' before the call")
                .hasStackTraceContaining("may hold a text of " + bound + " characters")
                .hasStackTraceContaining("string-variable-limit is only " + (bound - 1));
        assertThat(WIREMOCK.getAllServeEvents())
                .as("limit = bound - 1: no request")
                .isEmpty();
        assertThat(refuses.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    /**
     * The answer of the Slack and Mattermost APIs echoes the post: this stub answers with the request body it
     * received inside a JSON object, so the stored {@code chatResponseBody} is as long as the request body plus the
     * answer's own metadata. The bound is computed from the body the adapter renders, which for Slack carries the text
     * twice (the fallback {@code text} and the block) and escapes {@code &} as five characters.
     */
    @ParameterizedTest(name = "{0}: an echoing answer at limit = bound is stored, one below is refused")
    @ValueSource(strings = {"slack-api", "mattermost-api"})
    void anAnswerThatEchoesTheRequestBodyIsStoredAtTheBoundAndRefusedBeforeTheRequestBelowIt(String provider) {
        String text = "&".repeat(20);
        String echo = provider.equals("slack-api")
                ? "{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\",\"echo\":{{{request.body}}} }"
                : "{\"id\":\"postid00000000000000000001\",\"channel_id\":\"abcdefghij0123456789klmnop\",\"echo\":{{{request.body}}} }";
        WIREMOCK.stubFor(post(provider.equals("slack-api") ? "/api/chat.postMessage" : "/api/v4/posts")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(echo)));
        ChatChannelConfig probe = new ChatChannelConfig();
        probe.setProvider(provider);
        probe.setBaseUrl("http://localhost:1");
        probe.setToken("test-token-0000");
        probe.setDefaultChannel(provider.equals("slack-api") ? "C0123456789" : "abcdefghij0123456789klmnop");
        int bodyLength = new ChatClient("probe", probe)
                .requestBodyLength(ChatMessage.builder().text(text).build());
        int bound = 1024 + 6 * bodyLength;
        assertThat(bound).isLessThanOrEqualTo(4000);

        ProcessEngine sends = engine(provider, bound, "bpmn/chat-echo-delegate.bpmn");
        var instance =
                sends.getRuntimeService().startProcessInstanceByKey("chat-echo-delegate", Map.of("messageText", text));

        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
        String sent = WIREMOCK.getAllServeEvents().get(0).getRequest().getBodyAsString();
        assertThat(sent)
                .as("the bound counts exactly the rendered request body")
                .hasSize(bodyLength);
        Object stored = sends.getRuntimeService().getVariable(instance.getId(), "chatResponseBody");
        assertThat(stored).isInstanceOf(String.class);
        assertThat((String) stored).contains("\"echo\":" + sent).hasSizeLessThanOrEqualTo(bound);

        WIREMOCK.resetRequests();
        ProcessEngine refuses = engine(provider, bound - 1, "bpmn/chat-echo-delegate.bpmn");
        assertThatThrownBy(() -> refuses.getRuntimeService()
                        .startProcessInstanceByKey("chat-echo-delegate", Map.of("messageText", text)))
                .hasStackTraceContaining("may hold a text of " + bound + " characters")
                .hasStackTraceContaining("string-variable-limit is only " + (bound - 1));
        assertThat(WIREMOCK.getAllServeEvents()).as("no request").isEmpty();
    }
}
