/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import reference.PreInitFailingPlugin;
import reference.Recorder;
import reference.ReferencePlugin;

/** The plugin runs CIB seven plugins in Operaton's lifecycle, with the CIB seven view of the configuration. */
class CibsevenBridgePluginTest {

    private final List<ProcessEngine> engines = new ArrayList<>();

    @BeforeEach
    void clearRecorder() {
        Recorder.clear();
    }

    @AfterEach
    void closeEngines() {
        engines.forEach(ProcessEngine::close);
    }

    private ProcessEngine build(StandaloneInMemProcessEngineConfiguration cfg) {
        ProcessEngine engine = cfg.buildProcessEngine();
        engines.add(engine);
        return engine;
    }

    private static CibsevenBridgePlugin bridge(org.cibseven.bpm.engine.impl.cfg.ProcessEnginePlugin... plugins) {
        CibsevenBridgePlugin bridge = new CibsevenBridgePlugin();
        bridge.setForeignPlugins(List.of(plugins));
        return bridge;
    }

    @Test
    void foreignPluginLifecycleOrder() {
        ReferencePlugin plugin = new ReferencePlugin();
        StandaloneInMemProcessEngineConfiguration cfg =
                BridgeEngines.configuration("lifecycle", bridge(plugin), Map.of());
        ProcessEngine engine = build(cfg);

        String name = engine.getName();
        assertThat(plugin.lifecycle())
                .containsExactly("preInit:" + name, "postInit:" + name, "postProcessEngineBuild:" + name);
    }

    /**
     * BLOCKED (see the task report): every callback of a CIB seven {@code BpmnParseListener} takes an {@code Element}
     * and a process-model type, which are mapped only by Task 9. Until then the listener reaches Operaton (registered
     * through the configuration facade), and a deployment fails loudly naming the unmapped type rather than skipping
     * the listener.
     */
    @Test
    void foreignParseListenerFailsLoudlyUntilElementIsMapped() {
        ReferencePlugin plugin = new ReferencePlugin(true);
        ProcessEngine engine = build(BridgeEngines.configuration("parse-listener", bridge(plugin), Map.of()));
        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getCustomPreBPMNParseListeners()).hasSize(1);

        assertThatThrownBy(() -> TestEngines.deploy(engine, "waiting.bpmn", TestEngines.waitingProcess("waiting")))
                .hasRootCauseInstanceOf(UnsupportedOperationException.class)
                .rootCause()
                .hasMessageStartingWith("not implemented in the CIB seven bridge: ")
                .hasMessageContaining("Element");
        assertThat(Recorder.events()).isEmpty();
    }

    @Test
    void adminGroupsWriteThrough() {
        ReferencePlugin plugin = new ReferencePlugin();
        ProcessEngine engine = build(BridgeEngines.configuration("admins", bridge(plugin), Map.of()));

        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getAdminGroups()).contains("bridge-admins");
        org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl facade =
                org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(cfg);
        facade.getAdminGroups().add("late-admins");
        assertThat(cfg.getAdminGroups()).contains("bridge-admins", "late-admins");
        assertThat(facade).isSameAs(org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(cfg));
    }

    @Test
    void samePluginInListTwiceRunsOnce() {
        ReferencePlugin plugin = new ReferencePlugin();
        CibsevenBridgePlugin bridge = bridge(plugin, plugin);
        assertThat(bridge.getForeignPlugins()).containsExactly(plugin);

        ProcessEngine engine = build(BridgeEngines.configuration("twice", bridge, Map.of()));

        String name = engine.getName();
        assertThat(plugin.lifecycle())
                .containsExactly("preInit:" + name, "postInit:" + name, "postProcessEngineBuild:" + name);
        ProcessEngineConfigurationImpl cfg = (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        assertThat(cfg.getAdminGroups()).containsOnlyOnce("bridge-admins");
    }

    @Test
    void foreignPluginThrowsInPreInitFailsEngineStartup() {
        StandaloneInMemProcessEngineConfiguration cfg =
                BridgeEngines.configuration("refused", bridge(new PreInitFailingPlugin()), Map.of());

        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessage("reference plugin refuses engine " + cfg.getProcessEngineName())
                .hasCauseInstanceOf(org.cibseven.bpm.engine.ProcessEngineException.class);
    }
}
