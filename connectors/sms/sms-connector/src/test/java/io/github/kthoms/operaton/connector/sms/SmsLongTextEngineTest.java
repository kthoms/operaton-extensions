/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * CFG-9 through the real engine (operaton.cfg.xml: Spin JSON, string-variable-limit 2000) for the delegate: the
 * provider's message id of exactly the limit is a String variable, one character more a JSON object value that reads
 * back as the same String. The status callbacks are covered by {@link SmsCallbackBindingTest}.
 */
class SmsLongTextEngineTest extends AbstractSmsEngineTest {

    private static final String TO = "+4915112345678";
    private static final int LIMIT = 2000;

    @BeforeEach
    void deployModels() {
        deploy("sms-delegate");
    }

    @ParameterizedTest
    @ValueSource(ints = {LIMIT, LIMIT + 1})
    void aMessageIdAtTheLimitIsAStringAndOneMoreIsAJsonObjectValueThatReadsBackTheSame(int length) {
        assertThat(registry().stringVariableLimit()).isEqualTo(LIMIT);
        String messageId = "g".repeat(length);
        WIREMOCK.stubFor(post(urlEqualTo("/gateway/sms"))
                .willReturn(aResponse()
                        .withStatus(202)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messageId\":\"" + messageId + "\",\"status\":\"queued\"}")));

        ProcessInstance instance = start("sms-delegate", "to", TO);

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "reminderMessageId");
        assertThat(stored.getValue()).isEqualTo(messageId);
        if (length <= LIMIT) {
            assertThat(stored.getType()).isEqualTo(ValueType.STRING);
        } else {
            assertThat(stored.getType()).isEqualTo(ValueType.OBJECT);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "reminderMessageId"))
                .isEqualTo(messageId);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "reminderProviderStatus"))
                .isEqualTo("queued");
    }
}
