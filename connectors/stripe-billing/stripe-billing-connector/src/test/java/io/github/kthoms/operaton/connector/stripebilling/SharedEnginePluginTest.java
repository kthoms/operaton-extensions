/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5)
package io.github.kthoms.operaton.connector.stripebilling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link EnvStripeBillingPlugin} works
 * with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest {

    private static ProcessEngine engine(EnvStripeBillingPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("stripe-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(java.util.List.of(plugin));
        return configuration.buildProcessEngine();
    }

    private static final Map<String, String> VARIABLES = Map.of("STRIPE_API_KEY", "sk_test_abc123");
    private static final UnaryOperator<String> ENV = VARIABLES::get;

    @Test
    void theDocumentedSubclassRegistersWithNoPropertySet() throws Exception {
        EnvStripeBillingPlugin plugin = new EnvStripeBillingPlugin(ENV);
        ProcessEngine engine = engine(plugin);
        try {
            assertThat(plugin.getRegistry().account("default")).isNotNull();
        } finally {
            engine.close();
            if ((Object) plugin instanceof AutoCloseable closeable) {
                closeable.close();
            }
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvStripeBillingPlugin(name -> null)))
                .hasStackTraceContaining("default");
    }
}
