/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * An engine built in code as a shared-engine installation does: the documented subclass {@link EnvBigqueryPlugin}
 * works with no property set (DOC-14), and refuses to start without its environment.
 */
class SharedEnginePluginTest {

    private static ProcessEngine engine(EnvBigqueryPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("bigquery-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(plugin));
        return configuration.buildProcessEngine();
    }

    @Test
    void theDocumentedSubclassRegistersWithNoPropertySet(@TempDir Path dir) throws IOException {
        Path key = dir.resolve("sa.json");
        Files.writeString(key, "{\"type\":\"service_account\",\"client_email\":\"a@b.iam\"}");
        Map<String, String> variables = Map.of(
                "BIGQUERY_PROJECT_ID", "my-project",
                "BIGQUERY_CREDENTIALS_FILE", key.toString(),
                "BIGQUERY_MONTHLY_TOTALS_SQL", "SELECT 1");
        UnaryOperator<String> env = variables::get;
        EnvBigqueryPlugin plugin = new EnvBigqueryPlugin(env);
        ProcessEngine engine = engine(plugin);
        try {
            BigqueryConnectionRegistry registry = plugin.getRegistry();
            assertThat(registry.stringVariableLimit()).isEqualTo(2000);
            // the one connection is "default": an unknown name lists exactly it
            assertThatThrownBy(() -> registry.connection("other"))
                    .isInstanceOf(BigqueryConnectorException.class)
                    .hasMessageContaining("Unknown BigQuery connection 'other'")
                    .hasMessageContaining("[default]");
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        assertThatThrownBy(() -> engine(new EnvBigqueryPlugin(name -> null)))
                .hasStackTraceContaining("BigQuery connection 'default'");
    }
}
