/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * The shared-engine variant of the README: a subclass of the plugin that is registered by its class name
 * without properties (as {@code bpm-platform.xml} does), starts with the engine and serves a connector call.
 */
class SharedEnginePluginTest extends WireMockSupport {

    @Test
    void aSubclassRegisteredByClassNameWithoutPropertiesServesConnectorCalls() {
        WIREMOCK.stubFor(get(urlEqualTo("/api/v2/tickets/7.json"))
                .willReturn(okJson("{\"ticket\":{\"id\":7,\"subject\":\"Shared\",\"status\":\"open\"}}")));
        ProcessEngine engine = ProcessEngineConfiguration.createProcessEngineConfigurationFromResource(
                        "operaton-shared.cfg.xml")
                .buildProcessEngine();
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/zendesk-shared.bpmn")
                    .deploy();

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("zendesk-shared");

            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("sharedSubject")
                            .singleResult()
                            .getValue())
                    .isEqualTo("Shared");
            WIREMOCK.verify(getRequestedFor(urlEqualTo("/api/v2/tickets/7.json"))
                    .withHeader("Authorization", equalTo(TestInstances.BASIC)));
        } finally {
            engine.close();
        }
    }
}
