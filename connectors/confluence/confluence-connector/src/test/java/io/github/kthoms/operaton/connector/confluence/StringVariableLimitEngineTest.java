/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against the WireMock stand-in for Confluence: the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The
 * delegate's text results up to the limit are string variables, one character more is a JSON object value; a limit
 * outside 1 to 4000 stops the engine at startup; a change of Confluence whose result might not fit is refused before the
 * call when the engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest extends WireMockSupport {

    static final ProcessEngine DEFAULT_LIMIT = engine("confluence-limit-default", null, true);
    static final ProcessEngine RAISED_LIMIT = engine("confluence-limit-raised", 4000, true);
    static final ProcessEngine NO_SPIN = engine("confluence-limit-nospin", 100, false);
    static final ProcessEngine DEFAULT_NO_SPIN = engine("confluence-limit-default-nospin", null, false);

    private static ConfluenceConnectorPlugin plugin(Integer limit) {
        ConfluenceConnectorPlugin plugin = new ConfluenceConnectorPlugin();
        plugin.setInstances(Map.of("dc", TestInstances.dataCenter()));
        plugin.setDefaultInstance("dc");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, ConfluenceConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/confluence-limit-get.bpmn")
                .addClasspathResource("bpmn/confluence-limit-comment.bpmn")
                .addClasspathResource("bpmn/confluence-limit-comment-connector.bpmn")
                .deploy();
        return engine;
    }

    private static String page(String body) {
        return "{\"id\":\"4711\",\"type\":\"page\",\"status\":\"current\",\"title\":\"T\","
                + "\"space\":{\"key\":\"DOC\"},\"version\":{\"number\":1},"
                + "\"body\":{\"storage\":{\"value\":\"" + body + "\"}},"
                + "\"_links\":{\"webui\":\"/display/DOC/T\"}}";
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
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/confluence/rest/api/content/4711")).willReturn(okJson(page(description))));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("confluence-limit-get");

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "confluenceBody");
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
                        .variableName("confluenceBody")
                        .singleResult()
                        .getValue())
                .isEqualTo(description);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        ConfluenceConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("confluence-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        ConfluenceConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("confluence-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/confluence/rest/api/content"))
                .willReturn(okJson("{\"id\":\"900\",\"type\":\"comment\"}").withStatus(201)));

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("confluence-limit-comment", Map.of("commentText", "hi")))
                .hasStackTraceContaining("Refused the Confluence operation 'confluence-add-comment' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 100")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/confluence/rest/api/content")));
    }

    @Test
    void aConnectorChangeThatMightNotFitIsRefusedBeforeTheCallBecauseAConnectorCannotConvert() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/confluence/rest/api/content"))
                .willReturn(okJson("{\"id\":\"900\",\"type\":\"comment\"}").withStatus(201)));

        // even with Spin in the engine: the connector's output mapping unwraps a JSON value to a plain String
        ProcessEngine spin = build("confluence-limit-connector-100", plugin(100), true);
        try {
            spin.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/confluence-limit-comment-connector.bpmn")
                    .deploy();

            assertThatThrownBy(() -> spin.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "confluence-limit-comment-connector", Map.of("commentText", "hi")))
                    .hasStackTraceContaining(
                            "Refused the Confluence operation 'confluence-add-comment' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 100")
                    .hasStackTraceContaining("a connector cannot store a longer text");
        } finally {
            spin.close();
        }
        WIREMOCK.verify(0, postRequestedFor(urlPathEqualTo("/confluence/rest/api/content")));
    }

    @Test
    void aConnectorChangeRunsAtTheDefaultLimitBecauseTheResultIsShort() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/confluence/rest/api/content"))
                .willReturn(okJson("{\"id\":\"900\",\"type\":\"comment\"}").withStatus(201)));

        ProcessInstance instance = DEFAULT_NO_SPIN
                .getRuntimeService()
                .startProcessInstanceByKey("confluence-limit-comment-connector", Map.of("commentText", "hi"));

        assertThat(DEFAULT_NO_SPIN.getRuntimeService().getVariable(instance.getId(), "commentId"))
                .isEqualTo("900");
    }

    @Test
    void aConnectorCommentIsBoundedByItsIdsNotByAPageUrlSoALowLimitOf255RunsAnd254IsRefused() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/confluence/rest/api/content"))
                .willReturn(okJson("{\"id\":\"900\",\"type\":\"comment\"}").withStatus(201)));

        ProcessEngine ok = build("confluence-limit-comment-255", plugin(255), false);
        try {
            ok.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/confluence-limit-comment-connector.bpmn")
                    .deploy();
            ProcessInstance instance = ok.getRuntimeService()
                    .startProcessInstanceByKey("confluence-limit-comment-connector", Map.of("commentText", "hi"));
            assertThat(ok.getRuntimeService().getVariable(instance.getId(), "commentId"))
                    .isEqualTo("900");
        } finally {
            ok.close();
        }
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/confluence/rest/api/content")));

        ProcessEngine refused = build("confluence-limit-comment-254", plugin(254), false);
        try {
            refused.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/confluence-limit-comment-connector.bpmn")
                    .deploy();
            assertThatThrownBy(() -> refused.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "confluence-limit-comment-connector", Map.of("commentText", "hi")))
                    .hasStackTraceContaining("the result may hold a text of up to 255 characters")
                    .hasStackTraceContaining("string-variable-limit is only 254");
        } finally {
            refused.close();
        }
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/confluence/rest/api/content")));
    }

    @Test
    void aChangeRunsWhenTheEngineCanStoreAJsonObjectValue() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/confluence/rest/api/content"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"id\":\"900\",\"type\":\"comment\"}")));
        ProcessEngine spin = build("confluence-limit-write-spin", plugin(1), true);
        try {
            spin.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/confluence-limit-comment.bpmn")
                    .deploy();

            ProcessInstance instance = spin.getRuntimeService()
                    .startProcessInstanceByKey("confluence-limit-comment", Map.of("commentText", "hi"));

            TypedValue stored = spin.getRuntimeService().getVariableTyped(instance.getId(), "confluenceCommentId");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo("900");
        } finally {
            spin.close();
        }
    }

    @Test
    void aCommentOfAnySizeRunsWithoutSpinAtTheDefaultLimitBecauseTheResultIsShort() {
        WIREMOCK.stubFor(post(urlPathEqualTo("/confluence/rest/api/content"))
                .willReturn(okJson("{\"id\":\"900\",\"type\":\"comment\"}").withStatus(201)));

        ProcessInstance instance = DEFAULT_NO_SPIN
                .getRuntimeService()
                .startProcessInstanceByKey("confluence-limit-comment", Map.of("commentText", "c".repeat(3000)));

        TypedValue stored =
                DEFAULT_NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "confluenceCommentId");
        assertThat(stored).isInstanceOf(StringValue.class);
        WIREMOCK.verify(1, postRequestedFor(urlPathEqualTo("/confluence/rest/api/content")));
    }

    @Test
    void aReadIsNeverRefusedAndIssuesOnlyGetRequests() {
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/confluence/rest/api/content/4711")).willReturn(okJson(page("d".repeat(150)))));

        // below the floor of every write and without Spin: the read runs, only its storing fails, loudly
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService().startProcessInstanceByKey("confluence-limit-get"))
                .hasStackTraceContaining("Cannot store a text of 150 characters")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the Confluence operation"));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/confluence/rest/api/content/4711")));
        WIREMOCK.verify(0, postRequestedFor(anyUrl()));
        WIREMOCK.verify(0, putRequestedFor(anyUrl()));
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
