/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.connector.IcalDelegate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
 * ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The delegate's {@code icalText} up to the
 * limit is a string variable, one character more is a JSON object value that reads back as the same text; a limit
 * outside 1 to 4000 stops the engine at startup. The text is written by the delegate to the process and flushed to the
 * database at the user task, where an over-long string variable would fail.
 */
class StringVariableLimitEngineTest {

    static final ProcessEngine DEFAULT_LIMIT = engine("ical-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("ical-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("ical-limit-nospin", null, false);

    private static IcalConnectorPlugin plugin(Integer limit) {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, IcalConnectorPlugin plugin, boolean spin) {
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
        return configuration.buildProcessEngine();
    }

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        ProcessEngine engine = build(name, plugin(limit), spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/text-delegate.bpmn")
                .addClasspathResource("bpmn/text-delegate-mapped.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
    }

    /** The description whose calendar text (METHOD:PUBLISH, all-day event, one-day) is exactly {@code length}. */
    private static String descriptionForTextOfLength(int length) {
        IcalService service = IcalService.withDefaults();
        int characters = length;
        for (int attempt = 0; attempt < 6; attempt++) {
            String description = "d".repeat(characters);
            int actual = textLength(service, description);
            if (actual == length) {
                return description;
            }
            characters += length - actual;
        }
        throw new IllegalStateException("could not build a calendar text of " + length + " characters");
    }

    private static int textLength(IcalService service, String description) {
        return new String(
                        service.create(new IcalService.CreateRequest(
                                        "Long",
                                        java.time.LocalDate.of(2026, 3, 2),
                                        null,
                                        null,
                                        null,
                                        null,
                                        description,
                                        "fixed@operaton",
                                        null,
                                        null,
                                        null,
                                        "host@example.com",
                                        null,
                                        null,
                                        null,
                                        null))
                                .bytes(),
                        java.nio.charset.StandardCharsets.UTF_8)
                .length();
    }

    /** The text the delegate stores: the uid is random but has the length of the fixed one used for calibration. */
    private static int uidDifference() {
        return ("00000000-0000-0000-0000-000000000000@operaton").length() - "fixed@operaton".length();
    }

    private static String run(ProcessEngine engine, String process, int textLength) {
        String description = descriptionForTextOfLength(textLength - uidDifference());
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        process,
                        Variables.putValue("description", description)
                                .putValue("operation", "CREATE_EVENT")
                                .putValue("summary", "Long")
                                .putValue("start", "2026-03-02")
                                .putValue("organizer", "host@example.com")
                                .putValue("includeText", true));
        return instance.getId();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1500, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;

        String id = run(engine, "text-delegate", length);

        TypedValue stored = engine.getRuntimeService().getVariableTyped(id, "icalText");
        assertThat(stored.getValue()).isInstanceOf(String.class);
        assertThat((String) stored.getValue()).hasSize(length).startsWith("BEGIN:VCALENDAR");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("icalText")
                        .singleResult()
                        .getValue())
                .isEqualTo(stored.getValue());
    }

    @Test
    void anOutputMappingOfTheTypedValueKeepsTheJsonObjectValue() {
        String id = run(DEFAULT_LIMIT, "text-delegate-mapped", 2500);

        TypedValue stored = DEFAULT_LIMIT.getRuntimeService().getVariableTyped(id, "typedText");
        assertThat(stored).isInstanceOf(ObjectValue.class);
        assertThat((String) stored.getValue()).hasSize(2500);
    }

    @Test
    void aTextOverTheLimitOnAnEngineWithoutAJsonSerializerFailsWithAnExplanation() {
        String description = descriptionForTextOfLength(2001 - uidDifference());

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey(
                                "text-delegate",
                                Variables.putValue("description", description)
                                        .putValue("operation", "CREATE_EVENT")
                                        .putValue("summary", "Long")
                                        .putValue("start", "2026-03-02")
                                        .putValue("organizer", "host@example.com")
                                        .putValue("includeText", true)))
                .hasStackTraceContaining("Cannot store a text of 2001 characters (more than 2000")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
    }

    @Test
    void aTextWithinTheLimitRunsWithoutAJsonSerializer() {
        String id = run(NO_SPIN, "text-delegate", 2000);

        assertThat((Object) NO_SPIN.getRuntimeService().getVariableTyped(id, "icalText"))
                .isInstanceOf(StringValue.class);
    }

    @Test
    void theDelegateUsesTheDocumentedDefaultLimit() {
        assertThat((Object) new IcalDelegate(IcalService.withDefaults())).isNotNull();
        assertThat(IcalService.withDefaults().settings().stringVariableLimit()).isEqualTo(2000);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        IcalConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("ical-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(IcalOperationException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        IcalConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("ical-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getService().settings().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void theLimitCannotChangeAfterTheEngineStarted() {
        IcalConnectorPlugin plugin = plugin(null);
        plugin.getService();
        assertThatThrownBy(() -> plugin.setStringVariableLimit(4000)).isInstanceOf(IllegalStateException.class);
    }
}
