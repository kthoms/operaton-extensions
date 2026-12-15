/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class PagerDutyPluginLifecycleTest {

    private static PagerDutyPlugin plugin() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        PagerDutyPlugin plugin = new PagerDutyPlugin();
        plugin.setConfig(config);
        return plugin;
    }

    @Test
    void getRegistryBeforePreInitFails() {
        assertThatThrownBy(() -> plugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised");
    }

    @Test
    void preInitCreatesTheRegistry() {
        PagerDutyPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(PagerDutyConfig.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    @Test
    void closeIsIdempotentAndTheRegistryIsGoneAfterIt() {
        PagerDutyPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        plugin.close();
        assertThatCode(plugin::close).doesNotThrowAnyException();

        assertThatThrownBy(plugin::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void getRegistryAfterCloseSaysTheStateIsClosedNotUninitialised() {
        PagerDutyPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        plugin.close();

        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed")
                .hasMessageNotContaining("not initialised");
    }

    @Test
    void preInitTwiceKeepsTheSameRegistry() {
        PagerDutyPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        PagerDutyRegistry first = plugin.getRegistry();

        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThat(plugin.getRegistry()).isSameAs(first);
    }

    @Test
    void setConfigOnAPluginCreatedWithARegistryFails() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        PagerDutyPlugin plugin = new PagerDutyPlugin(new PagerDutyRegistry(config));

        assertThatThrownBy(() -> plugin.setConfig(config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("created with a registry");
    }

    @Test
    void aNullRegistryIsRefused() {
        assertThatThrownBy(() -> new PagerDutyPlugin(null)).isInstanceOf(PagerDutyException.class);
    }

    @Test
    void aGivenRegistryIsUsedAsIs() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        PagerDutyRegistry registry = new PagerDutyRegistry(config);
        PagerDutyPlugin plugin = new PagerDutyPlugin(registry);
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        assertThat(plugin.getRegistry()).isSameAs(registry);
    }
}
