/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.odata.delegate;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.odata.ODataPlugin;
import io.github.kthoms.operaton.connector.odata.ODataServiceConfig;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/**
 * An engine without Spin JSON cannot store a result text over the string-variable-limit. For an operation that
 * changes the remote system the delegate must find that out before the call: after it, every job retry would repeat
 * the change.
 */
class ODataDelegateNoSerializerTest {

    static final WireMockServer SERVER = new WireMockServer(wireMockConfig().dynamicPort());
    static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        SERVER.start();
        ODataServiceConfig config = new ODataServiceConfig();
        config.setServiceRoot("http://localhost:" + SERVER.port() + "/odata/v4/sales");
        config.setAuthentication(ODataServiceConfig.AUTH_NONE);
        ODataPlugin plugin = new ODataPlugin();
        plugin.setServices(Map.of("erp", config));
        plugin.setDefaultService("erp");
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("odata-no-spin");
        configuration.setJdbcUrl("jdbc:h2:mem:odata-no-spin;DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(plugin);
        engine = configuration.buildProcessEngine();
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
        SERVER.stop();
    }

    @BeforeEach
    void reset() {
        SERVER.resetAll();
    }

    private static void deploy(String id, String operation, String entityParameter) {
        var task = Bpmn.createExecutableProcess(id)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .serviceTask("call")
                .operatonClass(ODataDelegate.class)
                .operatonInputParameter("operation", operation)
                .operatonInputParameter("entitySet", "Customers");
        if (entityParameter != null) {
            task = task.operatonInputParameter("entity", entityParameter);
        }
        BpmnModelInstance model = task.userTask("wait").endEvent().done();
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(id + ".bpmn", model)
                .deploy();
    }

    @Test
    void createWithoutAJsonSerializerFailsBeforeTheCall() {
        SERVER.stubFor(post(urlEqualTo("/odata/v4/sales/Customers"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"Id\":1,\"Notes\":\"" + "x".repeat(3000) + "\"}")));
        deploy("create-no-spin", "create", "{\"Name\":\"Acme\"}");

        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("create-no-spin"))
                .hasStackTraceContaining("no serializer for the data format application/json")
                .hasStackTraceContaining("before the call");

        SERVER.verify(0, postRequestedFor(urlEqualTo("/odata/v4/sales/Customers")));
        assertThat(SERVER.getAllServeEvents()).isEmpty();
    }

    @Test
    void aQueryWithASmallResultStillWorksWithoutASerializer() {
        SERVER.stubFor(get(urlEqualTo("/odata/v4/sales/Customers"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"value\":[{\"Id\":1}]}")));
        deploy("query-no-spin", "query", null);

        var instance = engine.getRuntimeService().startProcessInstanceByKey("query-no-spin");

        assertThat(engine.getRuntimeService().getVariable(instance.getId(), "odataCount"))
                .isEqualTo(1);
    }
}
