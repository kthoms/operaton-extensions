/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Structure copied from connectors/pagerduty (AbstractEngineTest.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin, Spin and the n8n plugin,
 * whose configuration points at an in-JVM WireMock server (random port) that speaks the n8n webhook
 * and public API shapes; see {@code operaton.cfg.xml}.
 */
abstract class AbstractEngineTest {

    static final WireMockServer WIREMOCK;

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        System.setProperty("n8n.test.wiremock", "http://localhost:" + WIREMOCK.port());
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
    }

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("n8n-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    static Object variable(ProcessInstance instance, String name) {
        var historic = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return historic == null ? null : historic.getValue();
    }
}
