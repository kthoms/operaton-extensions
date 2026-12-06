/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jira.connector.JiraRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.connect.spi.Connector;

class JiraRegistrationTest {

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<JiraRequest> connector = Connectors.getConnector("jira-get-issue");
        JiraRequest request = connector.createRequest();
        request.setRequestParameter("issueKey", "OPS-7");

        assertThatThrownBy(request::execute)
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("process engine command");
    }

    @Test
    void failsLoudlyWhenThePluginIsNotRegisteredWithTheEngine() {
        ProcessEngineConfigurationImpl configuration = configuration("without-jira-plugin");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin()));
        withEngine(configuration, () -> {
            var commandExecutor = configuration.getCommandExecutorTxRequired();

            assertThatThrownBy(() -> commandExecutor.execute(context -> JiraInstanceRegistry.current()))
                    .isInstanceOf(JiraException.class)
                    .hasMessageContaining("JiraConnectorPlugin is not registered")
                    .hasMessageContaining("without-jira-plugin");
        });
    }

    @Test
    void thePluginIsFoundInsideACompositePluginAsSpringBootWrapsIt() {
        JiraInstanceRegistry registry = new JiraInstanceRegistry(Map.of("dc", validInstance()), null);
        ProcessEngineConfigurationImpl configuration = configuration("composite-jira-plugin");
        configuration.setProcessEnginePlugins(
                List.of(new CompositeProcessEnginePlugin(new JiraConnectorPlugin(registry))));
        withEngine(configuration, () -> {
            var found = configuration.getCommandExecutorTxRequired().execute(context -> JiraInstanceRegistry.current());

            assertThat(found).isSameAs(registry);
        });
    }

    @Test
    void thePluginHasNoRegistryBeforeTheEngineInitialisedIt() {
        assertThatThrownBy(new JiraConnectorPlugin()::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePluginBuildsAndClosesItsRegistryAtEngineStartup() {
        JiraConnectorPlugin plugin = new JiraConnectorPlugin();
        plugin.setInstances(Map.of("dc", validInstance()));
        ProcessEngineConfigurationImpl configuration = configuration("plugin-builds-registry");
        configuration.setProcessEnginePlugins(List.of(plugin));
        withEngine(configuration, () -> assertThat(plugin.getRegistry().names()).containsExactly("dc"));

        plugin.close();

        assertThatThrownBy(() -> plugin.getRegistry().instance("dc")).hasMessageContaining("closed");
    }

    @Test
    void thePluginDoesNotCloseARegistryItWasGiven() {
        JiraInstanceRegistry shared = new JiraInstanceRegistry(Map.of("dc", validInstance()), null);
        JiraConnectorPlugin first = new JiraConnectorPlugin(shared);
        JiraConnectorPlugin second = new JiraConnectorPlugin(shared);

        first.close();

        assertThat(second.getRegistry().instance("dc").name()).isEqualTo("dc");
        shared.close();
        assertThatThrownBy(() -> second.getRegistry().instance("dc")).hasMessageContaining("closed");
    }

    @Test
    void aMisconfiguredInstanceStopsTheEngineStart() {
        JiraConnectorPlugin plugin = new JiraConnectorPlugin();
        plugin.setInstances(Map.of("bad", new JiraInstanceConfig()));
        ProcessEngineConfigurationImpl configuration = configuration("bad-jira-config");
        configuration.setProcessEnginePlugins(List.of(plugin));

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasStackTraceContaining("Jira instance 'bad': deployment is required");
    }

    private static JiraInstanceConfig validInstance() {
        JiraInstanceConfig config = new JiraInstanceConfig();
        config.setDeployment("data-center");
        config.setBaseUrl("http://localhost:1/jira");
        config.setPersonalAccessToken("unused");
        return config;
    }

    private static ProcessEngineConfigurationImpl configuration(String name) {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        return configuration;
    }

    private static void withEngine(ProcessEngineConfigurationImpl configuration, Runnable body) {
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            body.run();
        } finally {
            engine.close();
        }
    }
}
