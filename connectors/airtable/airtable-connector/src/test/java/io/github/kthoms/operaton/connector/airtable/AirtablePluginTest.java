/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** Who owns the account registry, and the plugin's lifecycle around it. */
class AirtablePluginTest {

    private static Map<String, AirtableAccountConfig> accounts() {
        return Map.of("events", Fixture.account("https://api.airtable.com"));
    }

    @Test
    void theRegistryIsNotAvailableBeforeTheEngineInitialisesThePlugin() {
        AirtablePlugin plugin = new AirtablePlugin();
        plugin.setAccounts(accounts());

        assertThatThrownBy(plugin::getRegistry)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("The plugin was not initialised by a process engine yet");
    }

    @Test
    void theRegistryThePluginCreatedIsClosedWithThePluginAndCloseIsIdempotent() {
        AirtablePlugin plugin = new AirtablePlugin();
        plugin.setAccounts(accounts());
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());
        AirtableRegistry registry = plugin.getRegistry();
        assertThat(registry.account("events")).isNotNull();

        plugin.close();

        assertThatThrownBy(() -> registry.account("events"))
                .isInstanceOf(AirtableException.class)
                .hasMessage("The Airtable account registry is closed");
        assertThatCode(plugin::close).doesNotThrowAnyException();
        assertThatThrownBy(() -> registry.account("events")).hasMessage("The Airtable account registry is closed");
    }

    @Test
    void aRegistryPassedInStaysOpenWhenThePluginCloses() {
        AirtableRegistry registry = new AirtableRegistry(accounts(), null);
        AirtablePlugin plugin = new AirtablePlugin(registry);
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThat(plugin.getRegistry()).isSameAs(registry);
        plugin.close();
        plugin.close();

        assertThat(registry.account("events")).isNotNull();
        registry.close();
    }
}
