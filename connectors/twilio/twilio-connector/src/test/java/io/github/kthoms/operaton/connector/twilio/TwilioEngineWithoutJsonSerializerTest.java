/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * The class "a remote side effect first, the conversion of the result after it": on an engine without the Spin JSON
 * serializer, a write whose result may exceed the string-variable-limit is refused before any request, because a
 * failure to store the result after Twilio acted would make every job retry send the message again. A write that
 * fits, and every read, still works.
 */
class TwilioEngineWithoutJsonSerializerTest {

    private static ProcessEngine tiny;
    private static ProcessEngine standard;

    @BeforeAll
    static void startEngines() {
        tiny = engine("twilio-no-spin-tiny", 10);
        standard = engine("twilio-no-spin-standard", 2000);
    }

    private static ProcessEngine engine(String name, int limit) {
        TwilioConnectorPlugin plugin = new TwilioConnectorPlugin();
        plugin.setDefaultAccount("main");
        plugin.setStringVariableLimit(limit);
        plugin.setAccounts(Map.of("main", TwilioStub.main()));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        ProcessEngine built = configuration.buildProcessEngine();
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/twilio-send-delegate-wait.bpmn")
                .addClasspathResource("bpmn/twilio-fetch-delegate-wait.bpmn")
                .deploy();
        return built;
    }

    @AfterAll
    static void stop() {
        tiny.close();
        standard.close();
    }

    @BeforeEach
    void reset() {
        TwilioStub.reset();
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody(TwilioStub.messageJson("queued", TwilioStub.TO, TwilioStub.FROM))));
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse().withBody(TwilioStub.messageJson("delivered", TwilioStub.TO, TwilioStub.FROM))));
    }

    private static void send(ProcessEngine engine) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-send-delegate-wait", Map.of("account", "main", "phone", TwilioStub.TO));
    }

    private static void fetch(ProcessEngine engine) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-fetch-delegate-wait", Map.of("account", "main", "sid", TwilioStub.MESSAGE_SID));
    }

    @Test
    void aWriteThatMayNotFitTheLimitIsRefusedBeforeTheCallWithAnExplanation() {
        assertThatThrownBy(() -> send(tiny))
                .hasStackTraceContaining("Refused the Twilio operation 'twilio-send-message' before the call")
                .hasStackTraceContaining("string-variable-limit is only 10")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                .hasStackTraceContaining("raise the string-variable-limit to at least 512");
        assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
        assertThat(tiny.getRuntimeService().createProcessInstanceQuery().count())
                .isZero();
    }

    @Test
    void aWriteWhoseResultFitsTheLimitWorksWithoutSpin() {
        send(standard);

        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
    }

    @Test
    void aReadIsNotRefusedAndALongResultFailsAfterTheReadOnly() {
        fetch(standard);
        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);

        // a read changes nothing at Twilio, so a failure to store it is harmless to repeat
        assertThatThrownBy(() -> fetch(tiny))
                .hasStackTraceContaining("engine has no serializer for the data format application/json");
        assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(2);
        assertRolledBack(tiny);
    }

    /** The failed store committed nothing: no instance, no variable, no history of either. */
    private static void assertRolledBack(ProcessEngine engine) {
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("no process instance")
                .isZero();
        assertThat(engine.getRuntimeService().createVariableInstanceQuery().count())
                .as("no result variable committed")
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .as("no history")
                .isZero();
    }

    /** The edge of the assumed errorMessage bound (512): limit = bound sends, limit = bound - 1 is refused. */
    @ParameterizedTest
    @ValueSource(ints = {512, 511})
    void aWriteRunsAtTheBoundAndIsRefusedWithoutAnyRequestOneBelow(int limit) {
        ProcessEngine edge = engine("twilio-no-spin-edge-" + limit, limit);
        try {
            if (limit >= 512) {
                send(edge);
                assertThat(TwilioStub.SERVER.getAllServeEvents()).hasSize(1);
            } else {
                assertThatThrownBy(() -> send(edge))
                        .hasStackTraceContaining("Refused the Twilio operation 'twilio-send-message' before the call")
                        .hasStackTraceContaining("raise the string-variable-limit to at least 512");
                assertThat(TwilioStub.SERVER.getAllServeEvents()).isEmpty();
                assertRolledBack(edge);
            }
        } finally {
            edge.close();
        }
    }
}
