/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the chat plugin,
 * whose channels point at an in-JVM WireMock server that stands in for Slack, Teams and
 * Mattermost; see {@code operaton.cfg.xml}.
 */
abstract class AbstractChatEngineTest {

    static final WireMockServer WIREMOCK;

    static {
        WIREMOCK = new WireMockServer(wireMockConfig().dynamicPort());
        WIREMOCK.start();
        System.setProperty("chat.test.wiremock", "http://localhost:" + WIREMOCK.port());
        Runtime.getRuntime().addShutdownHook(new Thread(WIREMOCK::stop));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void resetWireMock() {
        WIREMOCK.resetAll();
    }

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("chat-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    /** Variables of the {@code chat-send} process: everything not given is a null variable. */
    static Map<String, Object> sendVariables(Object... keysAndValues) {
        Map<String, Object> variables = new HashMap<>();
        for (String name :
                new String[] {"cfg", "channel", "text", "title", "severity", "threadId", "fields", "links", "mentions"
                }) {
            variables.put(name, null);
        }
        for (int i = 0; i < keysAndValues.length; i += 2) {
            variables.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return variables;
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }
}
