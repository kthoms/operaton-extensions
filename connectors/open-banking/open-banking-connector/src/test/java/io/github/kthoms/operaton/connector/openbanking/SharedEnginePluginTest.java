/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * An engine built in code as a shared-engine installation does (sibling of connectors/stripe's
 * SharedEnginePluginTest): the documented subclass {@link EnvOpenBankingPlugin} works with no property set, and
 * refuses to start without its environment, naming the missing setting but never a value.
 */
class SharedEnginePluginTest {

    private static ProcessEngine engine(EnvOpenBankingPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("open-banking-shared-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setProcessEnginePlugins(List.of(plugin));
        return configuration.buildProcessEngine();
    }

    @Test
    void theDocumentedSubclassRegistersWithNoPropertySet() {
        Map<String, String> variables =
                Map.of("GOCARDLESS_SECRET_ID", "env-secret-id-0000", "GOCARDLESS_SECRET_KEY", "env-secret-key-0000");
        UnaryOperator<String> env = variables::get;
        EnvOpenBankingPlugin plugin = new EnvOpenBankingPlugin(env);
        ProcessEngine engine = engine(plugin);
        try {
            OpenBankingConfig bank = plugin.getRegistry().connection(null).config();
            assertThat(plugin.getRegistry().connection(null).name()).isEqualTo("bank");
            assertThat(bank.getSecretId()).isEqualTo("env-secret-id-0000");
            assertThat(bank.baseUri("connection 'bank': ")).hasToString(OpenBankingConfig.GOCARDLESS_HOST);
        } finally {
            engine.close();
        }
    }

    @Test
    void theDocumentedSubclassRefusesTheStartWithoutItsEnvironment() {
        Map<String, String> onlyKey = Map.of("GOCARDLESS_SECRET_KEY", "env-secret-key-0000");
        UnaryOperator<String> env = onlyKey::get;

        assertThatThrownBy(() -> engine(new EnvOpenBankingPlugin(env)))
                .hasStackTraceContaining("secret-id is required")
                .satisfies(e -> assertThat(stackTrace(e)).doesNotContain("env-secret-key-0000"));
    }

    private static String stackTrace(Throwable e) {
        java.io.StringWriter out = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }
}
