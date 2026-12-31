/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.github.kthoms.operaton.connector.rss.feed.Feeds;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.type.ValueType;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The delegate stores a text up to {@code string-variable-limit} characters as a string and a longer one as a JSON
 * object value that reads back as the same string (CFG-9), at the boundary of a small limit.
 */
class StringVariableLimitEngineTest {

    static final int LIMIT = 30;
    static final RssPlugin PLUGIN = new RssPlugin();
    static final WireMockServer SERVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        SERVER.start();
        PLUGIN.setAllowedHosts("127.0.0.1:" + SERVER.port());
        PLUGIN.setAllowInsecureHttp(true);
        PLUGIN.setStringVariableLimit(LIMIT);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stopServer() {
        SERVER.stop();
    }

    private TypedValue feedTitleOf(String title) {
        String path = "/t" + title.length() + ".xml";
        SERVER.stubFor(get(urlEqualTo(path))
                .willReturn(aResponse().withBody(Feeds.rss().replace("Regulator notices", title))));
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "fetch-delegate",
                        Map.of(
                                "feedUrl",
                                "http://127.0.0.1:" + SERVER.port() + path,
                                "sinceDate",
                                "2026-01-01T00:00:00Z"));
        return engine.getRuntimeService().getVariableTyped(instance.getId(), "title");
    }

    @Test
    @Deployment(resources = "bpmn/fetch-delegate.bpmn")
    void aTextAtTheLimitIsAString() {
        TypedValue title = feedTitleOf("t".repeat(LIMIT));

        assertThat(title.getType()).isEqualTo(ValueType.STRING);
        assertThat(title.getValue()).isEqualTo("t".repeat(LIMIT));
    }

    @Test
    @Deployment(resources = "bpmn/fetch-delegate.bpmn")
    void aTextOneOverTheLimitIsAJsonObjectValueWithTheSameText() {
        TypedValue title = feedTitleOf("t".repeat(LIMIT + 1));

        assertThat(title.getType()).isEqualTo(ValueType.OBJECT);
        assertThat(title.getValue()).isEqualTo("t".repeat(LIMIT + 1));
    }

    private ProcessInstance connectorWithTitle(String title) {
        String path = "/c" + title.length() + ".xml";
        SERVER.stubFor(get(urlEqualTo(path))
                // a link under the limit, so that only the title is at the boundary
                .willReturn(aResponse()
                        .withBody(Feeds.rss()
                                .replace("Regulator notices", title)
                                .replace("https://regulator.example.org/notices", "https://r.example/"))));
        java.util.Map<String, Object> variables = new java.util.HashMap<>();
        variables.put("feedUrl", "http://127.0.0.1:" + SERVER.port() + path);
        variables.put("sinceId", null);
        variables.put("etag", null);
        variables.put("maxResults", null);
        return engine.getRuntimeService().startProcessInstanceByKey("fetch-connector", variables);
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void theConnectorStoresATextAtTheLimit() {
        ProcessInstance instance = connectorWithTitle("c".repeat(LIMIT));

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "feedTitle"))
                .isEqualTo("c".repeat(LIMIT));
    }

    @Test
    @Deployment(resources = "bpmn/fetch-connector.bpmn")
    void theConnectorRefusesATextOverTheLimitNamingTheOutput() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> connectorWithTitle("c".repeat(LIMIT + 1)))
                .isInstanceOf(org.operaton.connect.ConnectorRequestException.class)
                .hasMessage(
                        "Connector 'rss-fetch' failed: The output 'feedTitle' has 31 characters, more than the string-variable-limit of 30: the connector cannot store longer text; use the rss delegate, which stores it as a JSON object value");
    }
}
