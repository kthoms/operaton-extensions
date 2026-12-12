/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) against the WireMock stand-in for Jira: the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The
 * delegate's text results up to the limit are string variables, one character more is a JSON object value; a limit
 * outside 1 to 4000 stops the engine at startup; a change of Jira whose result might not fit is refused before the
 * call when the engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest extends WireMockSupport {

    static final ProcessEngine DEFAULT_LIMIT = engine("jira-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("jira-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("jira-limit-nospin", 100, false);
    static final ProcessEngine DEFAULT_NO_SPIN = engine("jira-limit-default-nospin", null, false);

    private static JiraConnectorPlugin plugin(Integer limit) {
        JiraConnectorPlugin plugin = new JiraConnectorPlugin();
        plugin.setInstances(Map.of("dc", TestInstances.dataCenter()));
        plugin.setDefaultInstance("dc");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, JiraConnectorPlugin plugin, boolean spin) {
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
        return configuration.buildProcessEngine();
    }

    private static ProcessEngine engine(String name, Integer limit, boolean spin) {
        ProcessEngine engine = build(name, plugin(limit), spin);
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/jira-limit-get.bpmn")
                .addClasspathResource("bpmn/jira-limit-comment.bpmn")
                .deploy();
        return engine;
    }

    @AfterAll
    static void stop() {
        DEFAULT_LIMIT.close();
        RAISED_LIMIT.close();
        NO_SPIN.close();
        DEFAULT_NO_SPIN.close();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void textUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String engineName, int length, boolean string) {
        ProcessEngine engine = "default".equals(engineName) ? DEFAULT_LIMIT : RAISED_LIMIT;
        String description = "d".repeat(length);
        WIREMOCK.stubFor(get(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7"))
                .willReturn(okJson("{\"id\":\"10001\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"s\","
                        + "\"status\":{\"name\":\"Open\"},\"description\":\"" + description + "\"}}")));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("jira-limit-get");

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "jiraDescription");
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(description);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("jiraDescription")
                        .singleResult()
                        .getValue())
                .isEqualTo(description);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        JiraConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("jira-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        JiraConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("jira-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7/comment"))
                .willReturn(okJson("{\"id\":\"900\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")
                        .withStatus(201)));

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("jira-limit-comment", Map.of("commentText", "hi")))
                .hasStackTraceContaining("Refused the Jira operation 'jira-add-comment' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 100")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7/comment")));
    }

    @Test
    void aChangeRunsWhenTheEngineCanStoreAJsonObjectValue() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7/comment"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"900\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")));
        ProcessEngine spin = build("jira-limit-write-spin", plugin(1), true);
        try {
            spin.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/jira-limit-comment.bpmn")
                    .deploy();

            ProcessInstance instance = spin.getRuntimeService()
                    .startProcessInstanceByKey("jira-limit-comment", Map.of("commentText", "hi"));

            TypedValue stored = spin.getRuntimeService().getVariableTyped(instance.getId(), "jiraCommentId");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo("900");
        } finally {
            spin.close();
        }
    }

    @Test
    void aCommentOfAnySizeRunsWithoutSpinAtTheDefaultLimitBecauseTheResultIsShort() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7/comment"))
                .willReturn(okJson("{\"id\":\"900\",\"created\":\"2026-12-05T08:00:00.000+0000\"}")
                        .withStatus(201)));

        ProcessInstance instance = DEFAULT_NO_SPIN
                .getRuntimeService()
                .startProcessInstanceByKey("jira-limit-comment", Map.of("commentText", "c".repeat(3000)));

        TypedValue stored = DEFAULT_NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "jiraCommentId");
        assertThat(stored).isInstanceOf(StringValue.class);
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7/comment")));
    }

    @Test
    void aReadIsNeverRefusedAndIssuesOnlyGetRequests() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7"))
                .willReturn(okJson("{\"id\":\"10001\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"s\","
                        + "\"status\":{\"name\":\"Open\"},\"description\":\"" + "d".repeat(150) + "\"}}")));

        // below the floor of every write and without Spin: the read runs, only its storing fails, loudly
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService().startProcessInstanceByKey("jira-limit-get"))
                .hasStackTraceContaining("Cannot store a text of 150 characters")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the Jira operation"));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/jira/rest/api/2/issue/OPS-7")));
        WIREMOCK.verify(0, postRequestedFor(anyUrl()));
        WIREMOCK.verify(0, putRequestedFor(anyUrl()));
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
