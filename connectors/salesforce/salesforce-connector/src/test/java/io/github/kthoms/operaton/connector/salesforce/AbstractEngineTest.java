/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the Salesforce
 * plugin, whose org points at an in-JVM WireMock server (random port) that stands in for the
 * Salesforce token endpoint and REST API; see {@code operaton.cfg.xml}.
 */
abstract class AbstractEngineTest {

    static final WireMockServer WIREMOCK;

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        System.setProperty("salesforce.test.wiremock", "http://localhost:" + WIREMOCK.port());
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
        Fixture.stubToken(WIREMOCK);
        // the engine, and with it the org's token cache, is shared by all engine test classes: without
        // this a test that expects a token request depends on running before the others
        engine.getProcessEngineConfiguration().getProcessEnginePlugins().stream()
                .filter(SalesforcePlugin.class::isInstance)
                .map(SalesforcePlugin.class::cast)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("SalesforcePlugin is not registered with the test engine"))
                .getRegistry()
                .forgetTokens();
    }

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("salesforce-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    static List<String> endedActivities(ProcessInstance instance) {
        return engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }
}
