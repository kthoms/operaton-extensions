/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Copied from connectors/pagerduty (PagerDutyPluginLifecycleTest.java) of this repository; the names were changed.
 */
package io.github.kthoms.operaton.connector.n8n;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class N8nPluginLifecycleTest {

    private static N8nPlugin plugin() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl("http://localhost:1");
        N8nPlugin plugin = new N8nPlugin();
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
        N8nPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        assertThat(plugin.getRegistry().stringVariableLimit()).isEqualTo(N8nConfig.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    @Test
    void closeIsIdempotentAndTheRegistryIsGoneAfterIt() {
        N8nPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        plugin.close();
        assertThatCode(plugin::close).doesNotThrowAnyException();

        assertThatThrownBy(plugin::getRegistry).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void getRegistryAfterCloseSaysTheStateIsClosedNotUninitialised() {
        N8nPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        plugin.close();

        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed")
                .hasMessageNotContaining("not initialised");
    }

    @Test
    void preInitTwiceKeepsTheSameRegistry() {
        N8nPlugin plugin = plugin();
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        N8nRegistry first = plugin.getRegistry();

        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThat(plugin.getRegistry()).isSameAs(first);
    }

    @Test
    void setConfigOnAPluginCreatedWithARegistryFails() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl("http://localhost:1");
        N8nPlugin plugin = new N8nPlugin(new N8nRegistry(config));

        assertThatThrownBy(() -> plugin.setConfig(config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("created with a registry");
    }

    @Test
    void aNullRegistryIsRefused() {
        assertThatThrownBy(() -> new N8nPlugin(null)).isInstanceOf(N8nException.class);
    }

    @Test
    void aGivenRegistryIsUsedAsIs() {
        N8nConfig config = new N8nConfig();
        config.setBaseUrl("http://localhost:1");
        N8nRegistry registry = new N8nRegistry(config);
        N8nPlugin plugin = new N8nPlugin(registry);
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        assertThat(plugin.getRegistry()).isSameAs(registry);
    }
}
