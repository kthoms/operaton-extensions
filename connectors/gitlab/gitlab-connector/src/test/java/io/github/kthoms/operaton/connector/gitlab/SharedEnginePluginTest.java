/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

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
 * Engines built in code as a shared-engine installation does: the documented subclass {@link
 * EnvGitlabConnectorPlugin} works with no property set, a plugin given a registry refuses accounts of its own, and
 * {@code close()} stops the thread the plugin's registry owns (and nothing else).
 */
class SharedEnginePluginTest {

    @BeforeEach
    void reset() {
        GitlabStub.reset();
    }

    private static ProcessEngine engine(ProcessEnginePlugin... plugins) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("gitlab-shared-" + UUID.randomUUID());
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
                    "GITLAB_URL", GitlabStub.url(), "GITLAB_TOKEN", GitlabStub.TOKEN, "GITLAB_PROJECT", "acme/platform")
            .get(name);

    @Test
    void theDocumentedSubclassServesConnectorsWithNoPropertySet() {
        GitlabStub.SERVER.stubFor(get(urlEqualTo(GitlabStub.PROJECT + "/pipelines/9"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"id\":9,\"status\":\"success\",\"ref\":\"main\",\"sha\":\"abc\","
                                + "\"web_url\":\"https://gitlab.example.com/p/9\"}")));
        EnvGitlabConnectorPlugin plugin = new EnvGitlabConnectorPlugin(ENV);
        ProcessEngine engine = engine(plugin);
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/gitlab-shared-engine.bpmn")
                    .deploy();

            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("gitlab-shared-engine");

            assertThat(instance.isEnded()).isTrue();
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("pipelineStatus")
                            .singleResult()
                            .getValue())
                    .isEqualTo("success");
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvGitlabConnectorPlugin(name -> null)))
                .hasStackTraceContaining("no credential configured");
    }

    @Test
    void aPluginGivenARegistryRefusesAccountsOfItsOwn() {
        GitlabAccountRegistry registry = new GitlabAccountRegistry(Map.of("a", GitlabStub.token()), null);
        try {
            GitlabConnectorPlugin withAccounts = new GitlabConnectorPlugin(registry);
            withAccounts.setAccounts(Map.of("b", GitlabStub.token()));
            assertThatThrownBy(() -> engine(withAccounts))
                    .hasStackTraceContaining("The plugin was given a registry, so its accounts and default account");

            GitlabConnectorPlugin withDefault = new GitlabConnectorPlugin(registry);
            withDefault.setDefaultAccount("a");
            assertThatThrownBy(() -> engine(withDefault)).hasStackTraceContaining("was given a registry");

            ProcessEngine fine = engine(new GitlabConnectorPlugin(registry));
            fine.close();
        } finally {
            registry.close();
        }
    }

    @Test
    void closeStopsTheRegistryItBuiltButNotOneItWasGiven() {
        GitlabConnectorPlugin owning = new GitlabConnectorPlugin();
        owning.setAccounts(Map.of("a", GitlabStub.token()));
        ProcessEngine engine = engine(owning);
        GitlabAccountRegistry owned = owning.getRegistry();
        engine.close();
        assertThat(owned.isClosed()).isFalse();
        owning.close();
        owning.close();
        assertThat(owned.isClosed()).isTrue();

        GitlabAccountRegistry given = new GitlabAccountRegistry(Map.of("a", GitlabStub.token()), null);
        try {
            GitlabConnectorPlugin borrowing = new GitlabConnectorPlugin(given);
            ProcessEngine second = engine(borrowing);
            second.close();
            borrowing.close();
            assertThat(given.isClosed()).isFalse();
        } finally {
            given.close();
        }
        // a plugin that never started has nothing to close
        new GitlabConnectorPlugin().close();
    }
}
