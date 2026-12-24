/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.confluence.connector.ConfluenceRequest;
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

class ConfluenceRegistrationTest {

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<ConfluenceRequest> connector = Connectors.getConnector("confluence-get-page");
        ConfluenceRequest request = connector.createRequest();
        request.setRequestParameter("pageId", "4711");

        assertThatThrownBy(request::execute)
                .isInstanceOf(ConfluenceException.class)
                .hasMessageContaining("process engine command");
    }

    @Test
    void failsLoudlyWhenThePluginIsNotRegisteredWithTheEngine() {
        ProcessEngineConfigurationImpl configuration = configuration("without-confluence-plugin");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin()));
        withEngine(configuration, () -> {
            var commandExecutor = configuration.getCommandExecutorTxRequired();

            assertThatThrownBy(() -> commandExecutor.execute(context -> ConfluenceInstanceRegistry.current()))
                    .isInstanceOf(ConfluenceException.class)
                    .hasMessageContaining("ConfluenceConnectorPlugin is not registered")
                    .hasMessageContaining("without-confluence-plugin");
        });
    }

    @Test
    void thePluginIsFoundInsideACompositePluginAsSpringBootWrapsIt() {
        ConfluenceInstanceRegistry registry = new ConfluenceInstanceRegistry(Map.of("dc", validInstance()), null);
        ProcessEngineConfigurationImpl configuration = configuration("composite-confluence-plugin");
        configuration.setProcessEnginePlugins(
                List.of(new CompositeProcessEnginePlugin(new ConfluenceConnectorPlugin(registry))));
        withEngine(configuration, () -> {
            var found = configuration
                    .getCommandExecutorTxRequired()
                    .execute(context -> ConfluenceInstanceRegistry.current());

            assertThat(found).isSameAs(registry);
        });
    }

    @Test
    void thePluginHasNoRegistryBeforeTheEngineInitialisedIt() {
        assertThatThrownBy(new ConfluenceConnectorPlugin()::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePluginBuildsAndClosesItsRegistryAtEngineStartup() {
        ConfluenceConnectorPlugin plugin = new ConfluenceConnectorPlugin();
        plugin.setInstances(Map.of("dc", validInstance()));
        ProcessEngineConfigurationImpl configuration = configuration("plugin-builds-registry");
        configuration.setProcessEnginePlugins(List.of(plugin));
        withEngine(configuration, () -> assertThat(plugin.getRegistry().names()).containsExactly("dc"));

        plugin.close();

        assertThatThrownBy(() -> plugin.getRegistry().instance("dc")).hasMessageContaining("closed");
    }

    @Test
    void thePluginDoesNotCloseARegistryItWasGiven() {
        ConfluenceInstanceRegistry shared = new ConfluenceInstanceRegistry(Map.of("dc", validInstance()), null);
        ConfluenceConnectorPlugin first = new ConfluenceConnectorPlugin(shared);
        ConfluenceConnectorPlugin second = new ConfluenceConnectorPlugin(shared);

        first.close();

        assertThat(second.getRegistry().instance("dc").name()).isEqualTo("dc");
        shared.close();
        assertThatThrownBy(() -> second.getRegistry().instance("dc")).hasMessageContaining("closed");
    }

    @Test
    void aMisconfiguredInstanceStopsTheEngineStart() {
        ConfluenceConnectorPlugin plugin = new ConfluenceConnectorPlugin();
        plugin.setInstances(Map.of("bad", new ConfluenceInstanceConfig()));
        ProcessEngineConfigurationImpl configuration = configuration("bad-confluence-config");
        configuration.setProcessEnginePlugins(List.of(plugin));

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasStackTraceContaining("Confluence instance 'bad': deployment is required");
    }

    private static ConfluenceInstanceConfig validInstance() {
        ConfluenceInstanceConfig config = new ConfluenceInstanceConfig();
        config.setDeployment("data-center");
        config.setBaseUrl("http://localhost:1/confluence");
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
