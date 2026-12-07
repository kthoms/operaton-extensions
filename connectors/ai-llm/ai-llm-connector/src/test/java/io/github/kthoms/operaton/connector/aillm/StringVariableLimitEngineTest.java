/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.aillm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The string-variable-limit inside a real engine (H2): the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). Text up to the limit is a
 * string variable, one character more is a JSON object value; a limit outside 1 to 4000 stops the
 * engine at startup.
 */
class StringVariableLimitEngineTest {

    static final LlmStubServer STUB = new LlmStubServer();

    static final ProcessEngine DEFAULT_LIMIT = engine("llm-limit-default", null);
    static final ProcessEngine RAISED_LIMIT = engine("llm-limit-raised", 4000);

    private static ProcessEngine engine(String name, Integer limit) {
        AiLlmPlugin plugin = TestEngines.plugin(STUB);
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        ProcessEngine engine = TestEngines.build(name, plugin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/llm-prompt-result-variable.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        STUB.close();
    }

    @BeforeEach
    void reset() {
        STUB.reset();
    }

    @ParameterizedTest(name = "limit {0}: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        String answer = "x".repeat(length);
        STUB.replyText(answer);

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("llm-prompt-result-variable");

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "answer");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(answer);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        AiLlmPlugin plugin = TestEngines.plugin(STUB);
        plugin.setStringVariableLimit(limit);

        assertThatThrownBy(() -> TestEngines.build("llm-limit-invalid-" + Math.abs(limit), plugin))
                .isInstanceOf(AiLlmException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        AiLlmPlugin plugin = TestEngines.plugin(STUB);
        plugin.setStringVariableLimit(limit);
        ProcessEngine engine = TestEngines.build("llm-limit-bound-" + limit, plugin);
        try {
            assertThat(plugin.getService().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }
}
