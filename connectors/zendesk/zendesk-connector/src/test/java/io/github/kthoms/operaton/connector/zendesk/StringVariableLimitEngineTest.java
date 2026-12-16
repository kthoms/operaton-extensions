/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
 * The string-variable-limit inside a real engine (H2, Spin JSON) against the WireMock stand-in for Zendesk: the
 * default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). The
 * delegate's text results up to the limit are string variables, one character more is a JSON object value; a limit
 * outside 1 to 4000 stops the engine at startup; a change of Zendesk whose result might not fit is refused before the
 * call when the engine cannot store a JSON object value.
 */
class StringVariableLimitEngineTest extends WireMockSupport {

    private static final String COMMENT_ANSWER = "{\"ticket\":{\"id\":7},\"audit\":{\"id\":1,"
            + "\"created_at\":\"2026-12-05T08:00:00Z\",\"events\":[{\"id\":900,\"type\":\"Comment\"}]}}";

    private static String ticketWithDescription(String description) {
        return "{\"ticket\":{\"id\":7,\"subject\":\"s\",\"status\":\"open\",\"description\":\"" + description + "\"}}";
    }

    static ProcessEngine DEFAULT_LIMIT;
    static ProcessEngine RAISED_LIMIT;
    static ProcessEngine NO_SPIN;
    static ProcessEngine DEFAULT_NO_SPIN;

    /** Runs after the WireMock lifecycle started, so the engines see the port of this class's server. */
    @BeforeAll
    static void startEngines() {
        DEFAULT_LIMIT = engine("zendesk-limit-default", null, true);
        RAISED_LIMIT = engine("zendesk-limit-raised", 4000, true);
        NO_SPIN = engine("zendesk-limit-nospin", 100, false);
        DEFAULT_NO_SPIN = engine("zendesk-limit-default-nospin", null, false);
    }

    private static ZendeskConnectorPlugin plugin(Integer limit) {
        ZendeskConnectorPlugin plugin = new ZendeskConnectorPlugin();
        plugin.setInstances(Map.of("oauth", TestInstances.oauth()));
        plugin.setDefaultInstance("oauth");
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessEngine build(String name, ZendeskConnectorPlugin plugin, boolean spin) {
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
                .addClasspathResource("bpmn/zendesk-limit-get.bpmn")
                .addClasspathResource("bpmn/zendesk-limit-comment.bpmn")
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
        WIREMOCK.stubFor(get(urlPathEqualTo("/proxy/api/v2/tickets/7.json"))
                .willReturn(okJson(ticketWithDescription(description))));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("zendesk-limit-get");

        TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "zendeskDescription");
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
                        .variableName("zendeskDescription")
                        .singleResult()
                        .getValue())
                .isEqualTo(description);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheEngineFromStarting(int limit) {
        ZendeskConnectorPlugin plugin = plugin(limit);

        assertThatThrownBy(() -> build("zendesk-limit-invalid-" + Math.abs(limit), plugin, true))
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        ZendeskConnectorPlugin plugin = plugin(limit);
        ProcessEngine engine = build("zendesk-limit-bound-" + limit, plugin, true);
        try {
            assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(limit);
        } finally {
            engine.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        WIREMOCK.stubFor(put(urlPathEqualTo("/proxy/api/v2/tickets/7.json"))
                .willReturn(okJson(COMMENT_ANSWER).withStatus(201)));

        assertThatThrownBy(() -> NO_SPIN.getRuntimeService()
                        .startProcessInstanceByKey("zendesk-limit-comment", Map.of("commentText", "hi")))
                .hasStackTraceContaining("Refused the Zendesk operation 'zendesk-add-comment' before the call")
                .hasStackTraceContaining("the string-variable-limit is only 100")
                .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
        WIREMOCK.verify(0, putRequestedFor(urlPathEqualTo("/proxy/api/v2/tickets/7.json")));
    }

    @Test
    void aChangeRunsWhenTheEngineCanStoreAJsonObjectValue() {
        WIREMOCK.stubFor(put(urlPathEqualTo("/proxy/api/v2/tickets/7.json")).willReturn(okJson(COMMENT_ANSWER)));
        ProcessEngine spin = build("zendesk-limit-write-spin", plugin(1), true);
        try {
            spin.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/zendesk-limit-comment.bpmn")
                    .deploy();

            ProcessInstance instance = spin.getRuntimeService()
                    .startProcessInstanceByKey("zendesk-limit-comment", Map.of("commentText", "hi"));

            TypedValue stored = spin.getRuntimeService().getVariableTyped(instance.getId(), "zendeskCreatedAt");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo("2026-12-05T08:00:00Z");
        } finally {
            spin.close();
        }
    }

    @Test
    void aCommentOfAnySizeRunsWithoutSpinAtTheDefaultLimitBecauseTheResultIsShort() {
        WIREMOCK.stubFor(put(urlPathEqualTo("/proxy/api/v2/tickets/7.json"))
                .willReturn(okJson(COMMENT_ANSWER).withStatus(201)));

        ProcessInstance instance = DEFAULT_NO_SPIN
                .getRuntimeService()
                .startProcessInstanceByKey("zendesk-limit-comment", Map.of("commentText", "c".repeat(3000)));

        TypedValue stored = DEFAULT_NO_SPIN.getRuntimeService().getVariableTyped(instance.getId(), "zendeskCreatedAt");
        assertThat(stored).isInstanceOf(StringValue.class);
        WIREMOCK.verify(1, putRequestedFor(urlPathEqualTo("/proxy/api/v2/tickets/7.json")));
    }

    @Test
    void aReadIsNeverRefusedAndIssuesOnlyGetRequests() {
        WIREMOCK.stubFor(get(urlPathEqualTo("/proxy/api/v2/tickets/7.json"))
                .willReturn(okJson(ticketWithDescription("d".repeat(150)))));

        // below the floor of every write and without Spin: the read runs, only its storing fails, loudly
        assertThatThrownBy(() -> NO_SPIN.getRuntimeService().startProcessInstanceByKey("zendesk-limit-get"))
                .hasStackTraceContaining("Cannot store a text of 150 characters")
                .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the Zendesk operation"));
        WIREMOCK.verify(1, getRequestedFor(urlPathEqualTo("/proxy/api/v2/tickets/7.json")));
        WIREMOCK.verify(0, postRequestedFor(anyUrl()));
        WIREMOCK.verify(0, putRequestedFor(anyUrl()));
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
