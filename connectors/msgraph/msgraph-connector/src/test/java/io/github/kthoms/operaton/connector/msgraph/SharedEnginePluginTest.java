/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link EnvGraphConnectorPlugin} works
 * with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest {

    private static ProcessEngine engine(EnvGraphConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("msgraph-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(java.util.List.of(plugin));
        return configuration.buildProcessEngine();
    }

    private static final Map<String, String> VARIABLES = Map.of(
            "MSGRAPH_TENANT_ID",
            "tenant-1",
            "MSGRAPH_CLIENT_ID",
            "client-1",
            "MSGRAPH_CLIENT_SECRET",
            "secret-not-real");
    private static final UnaryOperator<String> ENV = VARIABLES::get;

    @Test
    void theDocumentedSubclassRegistersWithNoPropertySet() throws Exception {
        EnvGraphConnectorPlugin plugin = new EnvGraphConnectorPlugin(ENV);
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
        assertThatThrownBy(() -> engine(new EnvGraphConnectorPlugin(name -> null)))
                .hasStackTraceContaining("default");
    }
}
