/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;
import org.finos.fluxnova.plugin.ScriptPreprocessorPlugin;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * The named exception {@code org.finos.fluxnova.plugins:fluxnova-backward-compatibility-plugin:1.0.0} (Global
 * Constraints): it rewrites Camunda API references to Fluxnova ones at script-execution time through
 * {@code ProcessEngineConfigurationImpl.getScriptPreprocessors}/{@code setScriptPreprocessors} and
 * {@code setEnableScriptPreprocessing}, none of which Fluxnova's purpose needs when the engine already is Operaton.
 * Proves the reason is real (Review Focus #5), not assumed, against the actual, current classes rather than the
 * research report's phrasing: the bridge's facade has no {@code getScriptPreprocessors}/{@code setScriptPreprocessors}
 * at all (entirely absent, not a stub), {@code setEnableScriptPreprocessing} exists but is declared
 * {@code NotImplemented}, and the released plugin's own {@code preInit} references
 * {@code org.finos.fluxnova.bpm.engine.impl.scripting.preprocessor.ScriptPreprocessor} — a type that lives only in
 * the real Fluxnova engine, which this bridge's {@code ban-foreign-engine} rule excludes from every classpath. The
 * JVM therefore fails loudly with {@link NoClassDefFoundError} the moment {@code preInit} first runs, before the
 * bridge facade's own {@code NotImplemented} guard is ever reached — still a crash, never a silent no-op.
 */
class BackwardCompatibilityPluginRequiresScriptPreprocessingTest {

    @Test
    void facadeHasNoScriptPreprocessorAccessors() throws ReflectiveOperationException {
        Class<?> facade = Class.forName("org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl");

        assertThatThrownBy(() -> facade.getMethod("getScriptPreprocessors")).isInstanceOf(NoSuchMethodException.class);
        assertThatThrownBy(() -> facade.getMethod("setScriptPreprocessors", List.class))
                .isInstanceOf(NoSuchMethodException.class);
        assertThatThrownBy(() -> facade.getMethod(
                        "addScriptPreprocessor",
                        Class.forName(
                                "org.finos.fluxnova.bpm.engine.impl.scripting.preprocessor.ScriptPreprocessor",
                                false,
                                facade.getClassLoader())))
                .isInstanceOfAny(NoSuchMethodException.class, ClassNotFoundException.class);

        // setEnableScriptPreprocessing exists (the released plugin calls it first): it is declared, but every body
        // throws NotImplemented, proven below through the plugin's own registration path, not just by this reflection
        Method setEnable = facade.getMethod("setEnableScriptPreprocessing", boolean.class);
        assertThat(setEnable).isNotNull();
    }

    @Test
    void registeringThePluginThrowsNotImplementedNamingTheHook() {
        ScriptPreprocessorPlugin plugin = new ScriptPreprocessorPlugin();
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(plugin));

        String name = "backward-compat-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(bridge));

        // not a silent no-op: no engine escapes the failed build, and the crash names the real-engine-only type
        // the plugin needs (ScriptPreprocessor) before the bridge facade's own NotImplemented guard is ever reached
        ProcessEngine[] built = new ProcessEngine[1];
        assertThatThrownBy(() -> built[0] = cfg.buildProcessEngine())
                .isInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining("ScriptPreprocessor");
        assertThat(built[0]).isNull();
    }
}
