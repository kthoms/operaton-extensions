/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import static io.github.kthoms.operaton.connector.datatransform.Models.connector;
import static io.github.kthoms.operaton.connector.datatransform.Models.delegate;
import static io.github.kthoms.operaton.connector.datatransform.Models.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON): the default 2000 (the width of
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A result text up to the limit is a string
 * variable, one character more is a JSON object value that reads back as the same text; without a JSON serializer the
 * call fails with an explanation. The text is flushed to the database at the user task, where an over-long string
 * variable would fail.
 */
class StringVariableLimitEngineTest {

    static final ProcessEngine DEFAULT_LIMIT = engine("dt-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("dt-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("dt-limit-nospin", null, false);

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        DataTransformConnectorPlugin plugin = new DataTransformConnectorPlugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addString(
                        "delegate.bpmn",
                        delegate(
                                "echo-delegate",
                                inputs("operation", "JSONATA", "inputVariable", "payload", "expression", "text"),
                                inputs("echoed", "${execution.getVariableLocalTyped('dataTransformResult')}")))
                .addString(
                        "connector.bpmn",
                        connector(
                                "echo-connector",
                                inputs(
                                        "operation", "JSONATA",
                                        "inputVariable", "payload",
                                        "expression", "text",
                                        "resultVariable", "echoed"),
                                inputs()))
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
    }

    private static ProcessInstance start(ProcessEngine engine, String process, int length) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(process, Variables.putValue("payload", Map.of("text", "x".repeat(length))));
    }

    @ParameterizedTest(name = "{0}: {1} characters stored as a string: {2}")
    @CsvSource({
        "echo-delegate,2000,true",
        "echo-delegate,2001,false",
        "echo-connector,2000,true",
        "echo-connector,2001,false",
    })
    void theDefaultLimitIs2000Characters(String process, int length, boolean storedAsString) {
        ProcessInstance instance = start(DEFAULT_LIMIT, process, length);

        TypedValue value = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "echoed");
        assertThat(value.getValue()).isEqualTo("x".repeat(length));
        if (storedAsString) {
            assertThat(value).isInstanceOf(StringValue.class);
        } else {
            assertThat(value).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) value).getSerializationDataFormat()).isEqualTo("application/json");
        }
    }

    @ParameterizedTest(name = "{0}: {1} characters stored as a string: {2}")
    @CsvSource({
        "echo-delegate,4000,true",
        "echo-delegate,4001,false",
        "echo-connector,4000,true",
        "echo-connector,4001,false",
    })
    void aRaisedLimitOf4000HoldsOnTheOtherDatabases(String process, int length, boolean storedAsString) {
        ProcessInstance instance = start(RAISED_LIMIT, process, length);

        TypedValue value = RAISED_LIMIT.getRuntimeService().getVariableTyped(instance.getId(), "echoed");
        assertThat(value.getValue()).isEqualTo("x".repeat(length));
        assertThat(value instanceof StringValue).isEqualTo(storedAsString);
    }

    @Test
    void withoutAJsonSerializerALongTextFailsWithAnExplanationInsteadOfADatabaseError() {
        assertThat(NO_SPIN.getRuntimeService()
                        .getVariable(start(NO_SPIN, "echo-delegate", 2000).getId(), "echoed"))
                .isEqualTo("x".repeat(2000));

        assertThatThrownBy(() -> start(NO_SPIN, "echo-delegate", 2001))
                .hasMessageContaining("the engine has no serializer for the data format application/json")
                .hasMessageContaining("a text of 2001 characters (more than 2000, the string-variable-limit)");
        assertThatThrownBy(() -> start(NO_SPIN, "echo-connector", 2001))
                .hasMessageContaining("the engine has no serializer for the data format application/json");
    }

    @Test
    void aLimitOutsideOneTo4000StopsTheEngineAtStartup() {
        for (int limit : new int[] {0, 4001}) {
            assertThatThrownBy(() -> engine("dt-limit-invalid-" + limit, limit, true))
                    .hasStackTraceContaining("stringVariableLimit must be between 1 and 4000, got " + limit);
        }
    }
}
