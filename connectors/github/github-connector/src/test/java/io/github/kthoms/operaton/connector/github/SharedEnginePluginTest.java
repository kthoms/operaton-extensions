/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link
 * EnvGithubConnectorPlugin} works with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest {

    @BeforeEach
    void reset() {
        GithubStub.reset();
    }

    private static ProcessEngine engine(ProcessEnginePlugin... plugins) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("github-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> all = new java.util.ArrayList<>();
        all.add(new ConnectProcessEnginePlugin());
        all.addAll(List.of(plugins));
        configuration.setProcessEnginePlugins(all);
        return configuration.buildProcessEngine();
    }

    private static final UnaryOperator<String> ENV = name -> Map.of(
                    "GITHUB_API_URL",
                    GithubStub.url(),
                    "GITHUB_TOKEN",
                    GithubStub.TOKEN,
                    "GITHUB_OWNER",
                    "acme",
                    "GITHUB_REPO",
                    "platform")
            .get(name);

    @Test
    void theDocumentedSubclassServesConnectorsWithNoPropertySet() {
        GithubStub.SERVER.stubFor(get(urlEqualTo("/repos/acme/platform/pulls/77"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody(
                                "{\"id\":7,\"number\":77,\"state\":\"open\",\"draft\":false,\"merged\":false,\"mergeable\":true,\"mergeable_state\":\"clean\",\"title\":\"Bump\","
                                        + "\"html_url\":\"https://github.com/acme/platform/pull/77\","
                                        + "\"head\":{\"ref\":\"r\",\"sha\":\"abc123\"},\"base\":{\"ref\":\"main\"}}")));
        ProcessEngine engine = engine(new EnvGithubConnectorPlugin(ENV));
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/github-shared-engine.bpmn")
                    .deploy();

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("github-shared-engine");

            assertThat(instance.isEnded()).isTrue();
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("githubState")
                            .singleResult()
                            .getValue())
                    .isEqualTo("open");
        } finally {
            engine.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvGithubConnectorPlugin(name -> null)))
                .hasStackTraceContaining("no credential configured");
    }
}
