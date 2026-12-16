/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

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
 * EnvJiraConnectorPlugin} works with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest extends WireMockSupport {

    private static ProcessEngine engine(ProcessEnginePlugin... plugins) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("jira-shared-" + UUID.randomUUID());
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
                    "JIRA_URL", TestInstances.base(),
                    "JIRA_EMAIL", TestInstances.EMAIL,
                    "JIRA_API_TOKEN", TestInstances.API_TOKEN)
            .get(name);

    @Test
    void theDocumentedSubclassServesConnectorsWithNoPropertySet() {
        WIREMOCK.resetAll();
        WIREMOCK.stubFor(get(urlPathEqualTo("/rest/api/3/issue/OPS-7"))
                .willReturn(okJson("{\"id\":\"1\",\"key\":\"OPS-7\",\"fields\":{\"summary\":\"S\"}}")));
        ProcessEngine engine = engine(new EnvJiraConnectorPlugin(ENV));
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/jira-shared-engine.bpmn")
                    .deploy();

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("jira-shared-engine");

            assertThat(instance.isEnded()).isTrue();
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("jiraSummary")
                            .singleResult()
                            .getValue())
                    .isEqualTo("S");
        } finally {
            engine.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvJiraConnectorPlugin(name -> null)))
                .hasStackTraceContaining("base-url is required");
    }
}
