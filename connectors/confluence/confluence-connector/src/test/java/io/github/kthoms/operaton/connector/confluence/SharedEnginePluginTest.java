/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link
 * EnvConfluenceConnectorPlugin} works with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest extends WireMockSupport {

    private static ProcessEngine engine(ProcessEnginePlugin... plugins) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("confluence-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> all = new ArrayList<>();
        all.add(new ConnectProcessEnginePlugin());
        all.addAll(List.of(plugins));
        configuration.setProcessEnginePlugins(all);
        return configuration.buildProcessEngine();
    }

    private static final UnaryOperator<String> ENV = name -> Map.of(
                    "CONFLUENCE_URL", TestInstances.base(),
                    "CONFLUENCE_EMAIL", TestInstances.EMAIL,
                    "CONFLUENCE_API_TOKEN", TestInstances.API_TOKEN)
            .get(name);

    @Test
    void theDocumentedSubclassServesConnectorsWithNoPropertySet() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(
                get(urlPathEqualTo("/wiki/api/v2/pages/4711"))
                        .willReturn(
                                okJson(
                                        "{\"id\":\"4711\",\"status\":\"current\",\"title\":\"S\",\"spaceId\":\"1\",\"version\":{\"number\":1},\"body\":{\"storage\":{\"value\":\"x\"}},\"_links\":{\"webui\":\"/spaces/D/pages/4711\"}}")));
        ProcessEngine engine = engine(new EnvConfluenceConnectorPlugin(ENV));
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/confluence-shared-engine.bpmn")
                    .deploy();

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("confluence-shared-engine");

            assertThat(instance.isEnded()).isTrue();
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("confluenceTitle")
                            .singleResult()
                            .getValue())
                    .isEqualTo("S");
        } finally {
            engine.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvConfluenceConnectorPlugin(name -> null)))
                .hasStackTraceContaining("base-url is required");
    }
}
