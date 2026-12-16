/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.zendesk.connector.ZendeskRequest;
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

class ZendeskRegistrationTest {

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<ZendeskRequest> connector = Connectors.getConnector("zendesk-get-ticket");
        ZendeskRequest request = connector.createRequest();
        request.setRequestParameter("ticketId", "7");

        assertThatThrownBy(request::execute)
                .isInstanceOf(ZendeskException.class)
                .hasMessageContaining("process engine command");
    }

    @Test
    void failsLoudlyWhenThePluginIsNotRegisteredWithTheEngine() {
        ProcessEngineConfigurationImpl configuration = configuration("without-zendesk-plugin");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin()));
        withEngine(configuration, () -> {
            var commandExecutor = configuration.getCommandExecutorTxRequired();

            assertThatThrownBy(() -> commandExecutor.execute(context -> ZendeskInstanceRegistry.current()))
                    .isInstanceOf(ZendeskException.class)
                    .hasMessageContaining("ZendeskConnectorPlugin is not registered")
                    .hasMessageContaining("without-zendesk-plugin");
        });
    }

    @Test
    void thePluginIsFoundInsideACompositePluginAsSpringBootWrapsIt() {
        ZendeskInstanceRegistry registry = new ZendeskInstanceRegistry(Map.of("dc", validInstance()), null);
        ProcessEngineConfigurationImpl configuration = configuration("composite-zendesk-plugin");
        configuration.setProcessEnginePlugins(
                List.of(new CompositeProcessEnginePlugin(new ZendeskConnectorPlugin(registry))));
        withEngine(configuration, () -> {
            var found =
                    configuration.getCommandExecutorTxRequired().execute(context -> ZendeskInstanceRegistry.current());

            assertThat(found).isSameAs(registry);
        });
    }

    @Test
    void thePluginHasNoRegistryBeforeTheEngineInitialisedIt() {
        assertThatThrownBy(new ZendeskConnectorPlugin()::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePluginBuildsAndClosesItsRegistryAtEngineStartup() {
        ZendeskConnectorPlugin plugin = new ZendeskConnectorPlugin();
        plugin.setInstances(Map.of("dc", validInstance()));
        ProcessEngineConfigurationImpl configuration = configuration("plugin-builds-registry");
        configuration.setProcessEnginePlugins(List.of(plugin));
        withEngine(configuration, () -> assertThat(plugin.getRegistry().names()).containsExactly("dc"));

        plugin.close();

        assertThatThrownBy(() -> plugin.getRegistry().instance("dc")).hasMessageContaining("closed");
    }

    @Test
    void thePluginDoesNotCloseARegistryItWasGiven() {
        ZendeskInstanceRegistry shared = new ZendeskInstanceRegistry(Map.of("dc", validInstance()), null);
        ZendeskConnectorPlugin first = new ZendeskConnectorPlugin(shared);
        ZendeskConnectorPlugin second = new ZendeskConnectorPlugin(shared);

        first.close();

        assertThat(second.getRegistry().instance("dc").name()).isEqualTo("dc");
        shared.close();
        assertThatThrownBy(() -> second.getRegistry().instance("dc")).hasMessageContaining("closed");
    }

    @Test
    void aMisconfiguredInstanceStopsTheEngineStart() {
        ZendeskConnectorPlugin plugin = new ZendeskConnectorPlugin();
        plugin.setInstances(Map.of("bad", new ZendeskInstanceConfig()));
        ProcessEngineConfigurationImpl configuration = configuration("bad-zendesk-config");
        configuration.setProcessEnginePlugins(List.of(plugin));

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasStackTraceContaining("Zendesk instance 'bad': exactly one of subdomain and base-url is required");
    }

    private static ZendeskInstanceConfig validInstance() {
        ZendeskInstanceConfig config = new ZendeskInstanceConfig();
        config.setBaseUrl("http://localhost:1");
        config.setOauthAccessToken("unused");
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
