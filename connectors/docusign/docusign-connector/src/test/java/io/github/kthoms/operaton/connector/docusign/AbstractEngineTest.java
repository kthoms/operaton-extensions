/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** A real in-memory engine (H2) with the plugin, pointed at a WireMock server for DocuSign. */
abstract class AbstractEngineTest {

    protected WireMockServer server;
    protected ProcessEngine engine;
    protected DocusignPlugin plugin;
    protected DocusignConfig config;
    protected Clock clock = Clock.systemUTC();

    @BeforeEach
    void startEngine() {
        server = TestSupport.startServer();
        TestSupport.stubOAuth(server, 3600);
        config = TestSupport.config(server);
        customise(config);
        plugin = new DocusignPlugin(config);
        plugin.setClock(clock);
        plugin.setSleeper(d -> {});
        ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("docusign-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory(historyLevel());
        configuration.getProcessEnginePlugins().addAll(otherPlugins());
        configuration.getProcessEnginePlugins().add(plugin);
        engine = configuration.buildProcessEngine();
    }

    /** The history level of the engine; tests of the duplicate detection change it. */
    protected String historyLevel() {
        return "full";
    }

    /** Plugins registered before the DocuSign plugin (for example Spin); none by default. */
    protected List<ProcessEnginePlugin> otherPlugins() {
        return List.of();
    }

    /** Hook for tests that need other settings. */
    protected void customise(DocusignConfig config) {}

    @AfterEach
    void stopEngine() {
        engine.close();
        server.stop();
    }
}
