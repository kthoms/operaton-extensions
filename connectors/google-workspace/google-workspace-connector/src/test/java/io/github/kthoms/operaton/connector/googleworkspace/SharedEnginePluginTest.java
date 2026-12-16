/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link EnvGoogleWorkspacePlugin} works
 * with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest {

    private static ProcessEngine engine(EnvGoogleWorkspacePlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("google-workspace-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(java.util.List.of(plugin));
        return configuration.buildProcessEngine();
    }

    private static final Map<String, String> VARIABLES =
            Map.of("GOOGLE_SERVICE_ACCOUNT_KEY", Fixture.keyJson("http://localhost:1/token"));
    private static final UnaryOperator<String> ENV = VARIABLES::get;

    @Test
    void theDocumentedSubclassRegistersWithNoPropertySet() throws Exception {
        EnvGoogleWorkspacePlugin plugin = new EnvGoogleWorkspacePlugin(ENV);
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
        assertThatThrownBy(() -> engine(new EnvGoogleWorkspacePlugin(name -> null)))
                .hasStackTraceContaining("default");
    }
}
