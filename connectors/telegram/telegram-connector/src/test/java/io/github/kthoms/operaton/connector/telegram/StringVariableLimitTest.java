/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * CFG-9 for the delegate's results: a text of exactly {@code string-variable-limit} characters is a string variable,
 * one more is a JSON object value that reads back as the same string; without a JSON serializer a send that may need
 * one is refused before the request; the limit itself is validated (the inbound values are covered by {@link
 * LongInboundValuesTest}).
 */
class StringVariableLimitTest {

    private static final String DOCUMENT = "{\"ok\":true,\"result\":{\"message_id\":7,\"chat\":{\"id\":42,"
            + "\"type\":\"private\"},\"date\":1700000000,\"document\":{\"file_id\":\"%s\"}}}";

    private FakeBotApi api;
    private ProcessEngine engine;
    private TelegramConnectorPlugin plugin;

    @BeforeEach
    void startApi() {
        api = new FakeBotApi();
    }

    @AfterEach
    void shutDown() {
        if (plugin != null) {
            plugin.close();
        }
        if (engine != null) {
            engine.close();
        }
        api.close();
    }

    private void start(boolean spin, Integer limit) {
        plugin = Engines.plugin(Map.of("main", Engines.bot(api, "111:limit-token")), List.of());
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        engine = spin ? Engines.buildWithSpin(plugin) : Engines.build(plugin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/telegram-delegate.bpmn")
                .deploy();
    }

    private ProcessInstance sendDocument() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("orderId", "4711");
        variables.put(
                "report",
                Variables.fileValue("report.pdf")
                        .file("PDF".getBytes(StandardCharsets.UTF_8))
                        .mimeType("application/pdf")
                        .create());
        return engine.getRuntimeService().startProcessInstanceByKey("telegram-delegate", variables);
    }

    private TypedValue stored(ProcessInstance instance) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("tgFileId")
                .singleResult()
                .getTypedValue();
    }

    @ParameterizedTest(name = "a file id of {0} characters with the limit 20")
    @ValueSource(ints = {19, 20, 21, 400})
    void aFileIdUpToTheLimitIsAStringAndALongerOneAJsonObjectValueThatReadsBackTheSame(int length) {
        start(true, 20);
        String fileId = "f".repeat(length);
        api.script("sendDocument", 200, DOCUMENT.formatted(fileId));

        ProcessInstance instance = sendDocument();

        TypedValue value = stored(instance);
        if (length <= 20) {
            assertThat(value).isInstanceOf(StringValue.class);
        } else {
            assertThat(value).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(value.getValue()).isEqualTo(fileId);
        assertThat(api.calls("sendDocument")).hasSize(1);
    }

    @Test
    void withoutAJsonSerializerASendThatMayNeedOneIsRefusedBeforeTheRequest() {
        start(false, 20);

        assertThatThrownBy(this::sendDocument)
                .hasStackTraceContaining("Refused the Telegram operation 'sendDocument' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 20")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        assertThat(api.calls()).as("Telegram saw no request").isEmpty();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                .as("the refused send leaves no process instance")
                .isZero();
    }

    /** The assumed file id of 512 characters: limit = bound sends, limit = bound - 1 is refused without a request. */
    @ParameterizedTest(name = "limit {0}: {1}")
    @CsvSource({"512, sent", "511, refused"})
    void withoutAJsonSerializerTheEdgeOfTheAssumedFileIdLengthDecidesBeforeTheRequest(int limit, String outcome) {
        start(false, limit);

        if (outcome.equals("sent")) {
            ProcessInstance instance = sendDocument();
            assertThat(api.calls("sendDocument"))
                    .as("limit = bound: the request is made")
                    .hasSize(1);
            assertThat(stored(instance)).isInstanceOf(StringValue.class);
        } else {
            assertThatThrownBy(this::sendDocument)
                    .hasStackTraceContaining("Refused the Telegram operation 'sendDocument' before the call")
                    .hasStackTraceContaining("a file id of 512 characters")
                    .hasStackTraceContaining("the string-variable-limit is only 511");
            assertThat(api.calls()).as("limit = bound - 1: no request").isEmpty();
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        }
    }

    @Test
    void withoutAJsonSerializerTheDefaultLimitNeedsNoSerializerForTheSend() {
        start(false, null);

        ProcessInstance instance = sendDocument();

        assertThat(api.calls("sendDocument")).hasSize(1);
        assertThat(stored(instance)).isInstanceOf(StringValue.class);
        assertThat(stored(instance).getValue()).isEqualTo("BQACdoc");
    }

    /** ERR-9: Telegram confirmed the send; a file id one character over the assumed bound cannot be stored. */
    @Test
    void withoutAJsonSerializerAnAnswerOverTheLimitAfterTheConfirmedSendLeavesOnlyThatVariableUnset() {
        start(false, 512);
        api.script("sendDocument", 200, DOCUMENT.formatted("f".repeat(513)));
        ProcessInstance instance;
        var logs = InboundSupport.capture();
        try {
            instance = sendDocument();

            assertThat(logs.list)
                    .filteredOn(e -> e.getLevel() == Level.WARN)
                    .singleElement()
                    .satisfies(e -> assertThat(e.getFormattedMessage())
                            .contains("sendDocument")
                            .contains("'tgFileId'")
                            .contains("Leaving it unset")
                            .doesNotContain("f".repeat(513)));
        } finally {
            InboundSupport.release(logs);
        }

        assertThat(api.calls("sendDocument")).as("exactly one request").hasSize(1);
        var variables = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(variables).extracting("name").doesNotContain("tgFileId");
        assertThat(variables).extracting("name").contains("tgOk", "tgMessageId", "tgChatId", "tgDate");
    }

    @Test
    void withoutAJsonSerializerAnAnswerLongerThanTheDefaultLimitDoesNotFailTheConfirmedSend() {
        start(false, null);
        api.script("sendDocument", 200, DOCUMENT.formatted("f".repeat(2001)));

        ProcessInstance instance = sendDocument();

        assertThat(api.calls("sendDocument")).hasSize(1);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("tgFileId")
                        .count())
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineNamingTheSetting(int limit) {
        plugin = Engines.plugin(Map.of("main", Engines.bot(api, "111:limit-token")), List.of());
        plugin.setStringVariableLimit(limit);

        assertThatThrownBy(() -> engine = Engines.build(plugin))
                .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void theDefaultLimitIs2000() {
        assertThat(new TelegramConnectorPlugin().getStringVariableLimit()).isEqualTo(2000);
        assertThat(TelegramBotRegistry.DEFAULT_STRING_VARIABLE_LIMIT).isEqualTo(2000);
    }
}
