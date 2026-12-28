/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql.delegate;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.graphql.GraphqlEndpointConfig;
import io.github.kthoms.operaton.connector.graphql.GraphqlPlugin;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * Engines that are configured differently from the shared test engine: one without Spin JSON, which cannot store a
 * result text over the string-variable-limit (for a mutation the delegate must find that out before the call, because
 * after it every job retry would repeat the change), and one without the plugin.
 */
class GraphqlDelegateEngineConfigurationTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());
    static ProcessEngine engine;
    static ProcessEngine engineWithoutPlugin;

    @BeforeAll
    static void startEngines() {
        SERVER.start();
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl("http://localhost:" + SERVER.port() + "/graphql");
        config.setAuthentication(GraphqlEndpointConfig.AUTH_NONE);
        GraphqlPlugin plugin = new GraphqlPlugin();
        plugin.setEndpoints(Map.of("main", config));
        StandaloneInMemProcessEngineConfiguration withPlugin = engineConfiguration("graphql-no-spin");
        withPlugin.getProcessEnginePlugins().add(plugin);
        engine = withPlugin.buildProcessEngine();
        engineWithoutPlugin = engineConfiguration("graphql-no-plugin").buildProcessEngine();
    }

    private static StandaloneInMemProcessEngineConfiguration engineConfiguration(String name) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name + "-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        return configuration;
    }

    @AfterAll
    static void stopEngines() {
        engine.close();
        engineWithoutPlugin.close();
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
    }

    private static void deploy(ProcessEngine target, String id, String query) {
        BpmnModelInstance model = Bpmn.createExecutableProcess(id)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("call")
                .operatonClass(GraphqlDelegate.class)
                .operatonInputParameter("query", query)
                .userTask("wait")
                .endEvent()
                .done();
        target.getRepositoryService()
                .createDeployment()
                .addModelInstance(id + ".bpmn", model)
                .deploy();
    }

    @Test
    void aMutationWithoutAJsonSerializerFailsBeforeTheCall() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(200).withBody("{\"data\":{\"pay\":\"" + "x".repeat(3000) + "\"}}")));
        deploy(engine, "mutation-no-spin", "mutation { pay }");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("mutation-no-spin"))
                .hasStackTraceContaining("no serializer for the data format application/json")
                .hasStackTraceContaining("before the call");

        SERVER.verify(0, postRequestedFor(urlEqualTo("/graphql")));
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void aQueryWithASmallResultStillWorksWithoutASerializer() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(aResponse().withStatus(200).withBody("{\"data\":{\"ping\":\"pong\"}}")));
        deploy(engine, "query-no-spin", "{ ping }");

        var instance = engine.getRuntimeService().startProcessInstanceByKey("query-no-spin");

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "graphqlStatus"))
                .isEqualTo(200);
        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "graphqlDataJson"))
                .isEqualTo("{\"ping\":\"pong\"}");
    }

    @Test
    void aQueryWithAResultOverTheLimitFailsLoudlyWithoutASerializer() {
        SERVER.stubFor(post(urlEqualTo("/graphql"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"data\":{\"ping\":\"" + "x".repeat(3000) + "\"}}")));
        deploy(engine, "long-query-no-spin", "{ ping }");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("long-query-no-spin"))
                .hasStackTraceContaining("no serializer for the data format application/json")
                .hasStackTraceContaining("a text of");
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("long-query-no-spin")
                        .count())
                .isZero();
    }

    @Test
    void anEngineWithoutThePluginFailsLoudlyNamingThePlugin() {
        deploy(engineWithoutPlugin, "no-plugin", "{ ping }");

        assertThatThrownBy(() -> engineWithoutPlugin.getRuntimeService().startProcessInstanceByKey("no-plugin"))
                .hasStackTraceContaining("GraphqlPlugin is not registered with process engine");
    }
}
