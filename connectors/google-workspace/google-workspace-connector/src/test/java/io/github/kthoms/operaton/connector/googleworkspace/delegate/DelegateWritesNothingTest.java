/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.delegate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.googleworkspace.GoogleWorkspaceException;
import io.github.kthoms.operaton.connector.googleworkspace.internal.LongText;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * The delegate converts every result before it writes the first variable. Called directly with a
 * recording execution (no transaction that could roll a write back) on an engine without a JSON
 * serializer, a failing conversion must leave no setVariable call behind, however early the short
 * results come in the result map.
 */
class DelegateWritesNothingTest {

    private static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("googleworkspace-writes-nothing");
        configuration.setJdbcUrl("jdbc:h2:mem:googleworkspace-writes-nothing;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        engine = configuration.buildProcessEngine();
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
    }

    /** Records setVariable; every other call the delegate may make besides getProcessEngine fails loudly. */
    private static final class Recorder {
        final List<String> written = new ArrayList<>();

        DelegateExecution execution() {
            ProcessEngine processEngine = (ProcessEngine) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {ProcessEngine.class}, (proxy, method, args) -> {
                        if (method.getName().equals("getProcessEngineConfiguration")) {
                            return engine.getProcessEngineConfiguration();
                        }
                        throw new UnsupportedOperationException("not expected: " + method);
                    });
            return (DelegateExecution) Proxy.newProxyInstance(
                    getClass().getClassLoader(), new Class<?>[] {DelegateExecution.class}, (proxy, method, args) -> {
                        switch (method.getName()) {
                            case "setVariable" -> {
                                written.add((String) args[0]);
                                return null;
                            }
                            case "getProcessEngine" -> {
                                return processEngine;
                            }
                            default -> throw new UnsupportedOperationException("not expected: " + method);
                        }
                    });
        }
    }

    @Test
    void aLongResultWithoutAJsonSerializerWritesNothingAndNamesTheVariable() {
        Recorder recorder = new Recorder();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("first", "short");
        result.put("second", true);
        result.put("valuesJson", "n".repeat(LongText.DEFAULT_STRING_VARIABLE_LIMIT + 1));
        result.put("last", "short too");

        assertThatThrownBy(() -> new GoogleWorkspaceDelegate()
                        .writeResults(recorder.execution(), Map.of(), result, LongText.DEFAULT_STRING_VARIABLE_LIMIT))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot store the variable 'googleValuesJson'")
                .hasMessageContaining("operaton-engine-plugin-spin");
        assertThat(recorder.written).isEmpty();
    }

    @Test
    void shortResultsAreAllWritten() {
        Recorder recorder = new Recorder();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("first", "short");
        result.put("second", true);
        result.put("third", "n".repeat(LongText.DEFAULT_STRING_VARIABLE_LIMIT));

        new GoogleWorkspaceDelegate()
                .writeResults(recorder.execution(), Map.of(), result, LongText.DEFAULT_STRING_VARIABLE_LIMIT);

        assertThat(recorder.written).containsExactly("googleFirst", "googleSecond", "googleThird");
    }

    @Test
    void aLongCharSequenceOtherThanAStringIsCheckedToo() {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        StringBuilder text = new StringBuilder("n".repeat(LongText.DEFAULT_STRING_VARIABLE_LIMIT + 1));

        assertThatThrownBy(() ->
                        LongText.variableValue("variable", text, LongText.DEFAULT_STRING_VARIABLE_LIMIT, configuration))
                .isInstanceOf(GoogleWorkspaceException.class)
                .hasMessageContaining("Cannot store the variable 'variable'");
        StringBuilder shortText = new StringBuilder("short");
        assertThat(LongText.variableValue("variable", shortText, LongText.DEFAULT_STRING_VARIABLE_LIMIT, configuration))
                .isSameAs(shortText);
    }
}
