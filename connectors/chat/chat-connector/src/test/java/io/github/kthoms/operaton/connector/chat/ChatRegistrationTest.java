/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.chat.connector.ChatRequest;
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
import org.operaton.connect.spi.ConnectorRequest;

class ChatRegistrationTest {

    @Test
    void theConnectorIsRegisteredThroughTheConnectSpi() {
        Connector<? extends ConnectorRequest<?>> connector = Connectors.getConnector("chat-send");

        assertThat(connector).isNotNull();
        assertThat(connector.getId()).isEqualTo("chat-send");
    }

    @Test
    void failsLoudlyOutsideAnEngineCommand() {
        Connector<ChatRequest> connector = Connectors.getConnector("chat-send");
        ChatRequest request = connector.createRequest();
        request.setRequestParameter("text", "hello");

        assertThatThrownBy(request::execute)
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("process engine command");
    }

    @Test
    void failsLoudlyWhenThePluginIsNotRegisteredWithTheEngine() {
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("without-chat-plugin");
        configuration.setJdbcUrl("jdbc:h2:mem:without-chat-plugin;DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin()));
        withEngine(configuration, () -> {
            var commandExecutor = configuration.getCommandExecutorTxRequired();

            assertThatThrownBy(() -> commandExecutor.execute(context -> ChatChannelRegistry.current()))
                    .isInstanceOf(ChatException.class)
                    .hasMessageContaining("ChatConnectorPlugin is not registered")
                    .hasMessageContaining("without-chat-plugin");
        });
    }

    @Test
    void thePluginIsFoundInsideACompositePluginAsSpringBootWrapsIt() {
        ChatChannelRegistry registry = new ChatChannelRegistry(Map.of("generic", TestChannelsHolder.generic()), null);
        ChatConnectorPlugin plugin = new ChatConnectorPlugin(registry);
        CompositeProcessEnginePlugin composite = new CompositeProcessEnginePlugin(plugin);
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("composite-chat-plugin");
        configuration.setJdbcUrl("jdbc:h2:mem:composite-chat-plugin;DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(composite));
        withEngine(configuration, () -> {
            var found = configuration.getCommandExecutorTxRequired().execute(context -> ChatChannelRegistry.current());

            assertThat(found).isSameAs(registry);
        });
    }

    @Test
    void thePluginHasNoRegistryBeforeTheEngineInitialisedIt() {
        ChatConnectorPlugin plugin = new ChatConnectorPlugin();

        assertThatThrownBy(plugin::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void thePluginBuildsAndClosesItsRegistryAtEngineStartup() {
        ChatConnectorPlugin plugin = new ChatConnectorPlugin();
        plugin.setChannels(Map.of("generic", TestChannelsHolder.generic()));
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("plugin-builds-registry");
        configuration.setJdbcUrl("jdbc:h2:mem:plugin-builds-registry;DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(plugin));
        withEngine(configuration, () -> {
            assertThat(plugin.getRegistry().names()).containsExactly("generic");
        });
        plugin.close();
        assertThatThrownBy(() -> plugin.getRegistry().channel("generic")).hasMessageContaining("closed");
    }

    @Test
    void aMisconfiguredChannelStopsTheEngineStart() {
        ChatConnectorPlugin plugin = new ChatConnectorPlugin();
        plugin.setChannels(Map.of("bad", new ChatChannelConfig()));
        ProcessEngineConfigurationImpl configuration = (ProcessEngineConfigurationImpl)
                ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("bad-chat-config");
        configuration.setJdbcUrl("jdbc:h2:mem:bad-chat-config;DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(plugin));

        assertThatThrownBy(configuration::buildProcessEngine)
                .hasStackTraceContaining("Chat channel 'bad': provider is required");
    }

    private static void withEngine(ProcessEngineConfigurationImpl configuration, Runnable body) {
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            body.run();
        } finally {
            engine.close();
        }
    }

    /** A valid generic-webhook configuration; the URL is never called. */
    private static final class TestChannelsHolder {
        static ChatChannelConfig generic() {
            ChatChannelConfig config = new ChatChannelConfig();
            config.setProvider("generic-webhook");
            config.setWebhookUrl("http://localhost:1/relay");
            return config;
        }
    }
}
