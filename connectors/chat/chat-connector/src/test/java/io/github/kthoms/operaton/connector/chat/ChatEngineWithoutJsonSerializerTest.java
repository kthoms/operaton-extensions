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
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": on an engine without the Spin JSON
 * serializer, a post whose result may exceed the string-variable-limit is refused before any request, because a
 * failure to store the result after the post would make every job retry post the message again. A post that fits
 * still works.
 */
class ChatEngineWithoutJsonSerializerTest {

    static final WireMockServer WIREMOCK = start();
    static final ProcessEngine TINY = engine("chat-no-spin-tiny", 10, "slack-webhook");
    static final ProcessEngine STANDARD = engine("chat-no-spin-standard", 2000, "slack-webhook");
    static final ProcessEngine GENERIC = engine("chat-no-spin-generic", 2000, "generic-webhook");

    private static WireMockServer start() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    private static ProcessEngine engine(String name, int limit, String provider) {
        ChatChannelConfig generic = new ChatChannelConfig();
        generic.setProvider(provider);
        generic.setWebhookUrl("http://localhost:" + WIREMOCK.port() + "/relay/messages");
        generic.setConnectTimeout(Duration.ofSeconds(5));
        generic.setRequestTimeout(Duration.ofSeconds(5));
        ChatConnectorPlugin chat = new ChatConnectorPlugin();
        chat.setChannels(Map.of("generic", generic));
        chat.setStringVariableLimit(limit);
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), chat)); // no Spin
        ProcessEngine built = configuration.buildProcessEngine();
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/chat-generic-delegate.bpmn")
                .deploy();
        return built;
    }

    @AfterAll
    static void stop() {
        TINY.close();
        STANDARD.close();
        GENERIC.close();
        WIREMOCK.stop();
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(
                post("/relay/messages").willReturn(aResponse().withStatus(200).withBody("ok")));
    }

    @Test
    void aPostThatMayNotFitTheLimitIsRefusedBeforeTheCallWithAnExplanation() {
        assertThatThrownBy(() -> TINY.getRuntimeService().startProcessInstanceByKey("chat-generic-delegate"))
                .hasStackTraceContaining("Refused the Chat operation 'chat-send' before the call")
                .hasStackTraceContaining("string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                .hasStackTraceContaining("raise the string-variable-limit to at least 255");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
        assertThat(TINY.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aPostWhoseResultFitsTheLimitWorksWithoutSpin() {
        var instance = STANDARD.getRuntimeService().startProcessInstanceByKey("chat-generic-delegate");

        assertThat(WIREMOCK.getAllServeEvents()).hasSize(1);
        assertThat(STANDARD.getRuntimeService().getVariable(instance.getId(), "chatResponseBody"))
                .isEqualTo("ok");
    }

    @Test
    void aPostWhoseAnswerHasNoKnownLengthIsRefusedBeforeTheCallAtAnyLimit() {
        // a generic webhook answers whatever the relay returns
        assertThatThrownBy(() -> GENERIC.getRuntimeService().startProcessInstanceByKey("chat-generic-delegate"))
                .hasStackTraceContaining("Refused the Chat operation 'chat-send' before the call")
                .hasStackTraceContaining("unknown length")
                .hasStackTraceContaining("operaton-engine-plugin-spin");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }
}
