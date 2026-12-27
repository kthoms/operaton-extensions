/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.connect;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.connect.Connectors;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** The bridge registers the Fluxnova 7 connectors at postInit: after Operaton's connect plugin, before the build. */
class ConnectorRegistrationTimingTest {

    @Test
    void connectorsAreRegisteredBeforeTheEngineIsBuilt() {
        // a registry without the Fluxnova 7 connectors, as a fresh JVM has it
        Connectors.loadConnectors();
        assertThat((Object) Connectors.getConnector("fixture-echo")).isNull();

        List<String> seenAtPostInit = new ArrayList<>();
        ProcessEnginePlugin probe = new AbstractProcessEnginePlugin() {
            @Override
            public void postInit(ProcessEngineConfigurationImpl configuration) {
                seenAtPostInit.add(Connectors.getConnector("fixture-echo") == null ? "absent" : "registered");
            }
        };
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setJdbcUrl("jdbc:h2:mem:connector-timing;DB_CLOSE_DELAY=1000");
        configuration.setProcessEngineName("connector-timing");
        configuration.setJobExecutorActivate(false);
        // Operaton's connect plugin reloads the registry at preInit: the bridge must register after it
        configuration.setProcessEnginePlugins(
                List.of(new FluxnovaBridgePlugin(), new ConnectProcessEnginePlugin(), probe));

        ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(seenAtPostInit).containsExactly("registered");
        } finally {
            engine.close();
        }
    }
}
