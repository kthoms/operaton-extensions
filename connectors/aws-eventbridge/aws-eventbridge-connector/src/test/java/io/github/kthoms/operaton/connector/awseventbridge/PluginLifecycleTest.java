/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** TEST-10: the plugin refuses an invalid configuration at startup, a late change, and use after close. */
class PluginLifecycleTest {

    private static ProcessEngineConfigurationImpl configuration(AwsEventbridgePlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        String name = ProcessSupport.id("lifecycle");
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        return configuration;
    }

    @Test
    void anInvalidSettingStopsTheEngineAtStartupAndNamesTheSetting() {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        plugin.setMaxEntries(11);

        assertThatThrownBy(() -> configuration(plugin).buildProcessEngine())
                .hasMessageContaining("max-entries must be between 1 and 10");
    }

    @Test
    void aSettingCannotChangeOnceTheEngineStarted() {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        ProcessEngine engine = configuration(plugin).buildProcessEngine();
        try {
            assertThatThrownBy(() -> plugin.setMaxEntries(3))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessageContaining("configured already");
            assertThat(plugin.getRegistry().config().getMaxEntries()).isEqualTo(10);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void closeIsIdempotentAndAClosedPluginRefusesUse() {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        AwsEventbridgeRegistry registry = plugin.getRegistry();

        plugin.close();

        assertThatCode(plugin::close).doesNotThrowAnyException();
        assertThatThrownBy(plugin::getRegistry).hasMessageContaining("closed");
        assertThatCode(registry::close).doesNotThrowAnyException();
    }

    @Test
    void theDelegateBeansAreRegisteredWithTheEngineUnlessTurnedOff() {
        AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
        ProcessEngineConfigurationImpl configuration = configuration(plugin);
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(configuration.getBeans())
                    .containsKeys(AwsEventbridgePlugin.PUT_EVENTS_BEAN, AwsEventbridgePlugin.SCHEDULE_BEAN);
        } finally {
            engine.close();
            plugin.close();
        }
        AwsEventbridgePlugin off = new AwsEventbridgePlugin();
        off.setRegisterDelegateBeans(false);
        ProcessEngineConfigurationImpl without = configuration(off);
        ProcessEngine engine2 = without.buildProcessEngine();
        try {
            assertThat(without.getBeans() == null ? Map.of() : without.getBeans())
                    .doesNotContainKey(AwsEventbridgePlugin.PUT_EVENTS_BEAN);
        } finally {
            engine2.close();
            off.close();
        }
    }

    @Test
    void aConnectorOutsideAnEngineWithThePluginFailsLoudly() {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(ProcessSupport.id("no-plugin"));
        configuration.setJdbcUrl("jdbc:h2:mem:" + ProcessSupport.id("np") + ";DB_CLOSE_DELAY=1000");
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThatThrownBy(() -> configuration
                            .getCommandExecutorTxRequired()
                            .execute(context -> PutEventsAction.ID.isEmpty() ? null : AwsEventbridgeRegistry.current()))
                    .hasMessageContaining("AwsEventbridgePlugin is not registered with process engine");
        } finally {
            engine.close();
        }
    }
}
