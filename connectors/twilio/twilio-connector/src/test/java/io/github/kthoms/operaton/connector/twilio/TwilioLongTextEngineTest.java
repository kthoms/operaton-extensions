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

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * CFG-9 through the real engine (operaton.cfg.xml: Spin JSON, string-variable-limit 2000): a result text of exactly
 * the limit is a String variable, one character more is a JSON object value that reads back as the same String.
 */
class TwilioLongTextEngineTest {

    private static final int LIMIT = 2000;

    static {
        // the engine configuration reads the stub server's port from a system property set by TwilioStub
        TwilioStub.url();
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deployProcesses() {
        TwilioStub.reset();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("twilio-long-text")
                .addClasspathResource("bpmn/twilio-send-delegate-wait.bpmn")
                .addClasspathResource("bpmn/twilio-fetch-delegate-wait.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static String messageWithError(String errorMessage) {
        return TwilioStub.messageJson("failed", TwilioStub.TO, TwilioStub.FROM)
                .replace("\"error_message\":null", "\"error_message\":\"" + errorMessage + "\"");
    }

    private static TypedValue typed(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariableTyped(instance.getId(), name);
    }

    private static void assertStoredAs(ProcessInstance instance, String text) {
        TypedValue stored = typed(instance, "twilioErrorMessage");
        assertThat(stored.getValue()).isEqualTo(text);
        if (text.length() <= LIMIT) {
            assertThat(stored.getType()).isEqualTo(ValueType.STRING);
        } else {
            assertThat(stored.getType()).isEqualTo(ValueType.OBJECT);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "twilioErrorMessage"))
                .isEqualTo(text);
        assertThat(typed(instance, "twilioMessageSid").getValue()).isEqualTo(TwilioStub.MESSAGE_SID);
    }

    @ParameterizedTest
    @ValueSource(ints = {LIMIT, LIMIT + 1})
    void aWritesResultTextAtTheLimitIsAStringAndOneMoreIsAJsonObjectValueThatReadsBackTheSame(int length) {
        String text = "x".repeat(length);
        TwilioStub.SERVER.stubFor(post(urlPathEqualTo(TwilioStub.MESSAGES_PATH))
                .willReturn(aResponse().withStatus(201).withBody(messageWithError(text))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-send-delegate-wait", Map.of("account", "main", "phone", TwilioStub.TO));

        assertStoredAs(instance, text);
    }

    @ParameterizedTest
    @ValueSource(ints = {LIMIT, LIMIT + 1})
    void aReadsResultTextAtTheLimitIsAStringAndOneMoreIsAJsonObjectValueThatReadsBackTheSame(int length) {
        String text = "y".repeat(length);
        TwilioStub.SERVER.stubFor(get(urlPathEqualTo(TwilioStub.MESSAGE_PATH))
                .willReturn(aResponse().withBody(messageWithError(text))));

        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "twilio-fetch-delegate-wait", Map.of("account", "main", "sid", TwilioStub.MESSAGE_SID));

        assertStoredAs(instance, text);
    }
}
