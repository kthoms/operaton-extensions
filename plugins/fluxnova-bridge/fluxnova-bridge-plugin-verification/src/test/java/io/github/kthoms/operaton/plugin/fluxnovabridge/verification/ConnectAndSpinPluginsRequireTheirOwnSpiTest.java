/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import java.util.List;
import java.util.UUID;
import org.finos.fluxnova.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.finos.fluxnova.spin.plugin.impl.SpinProcessEnginePlugin;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/**
 * The named exceptions {@code org.finos.fluxnova.bpm:fluxnova-engine-plugin-connect:3.1.1} and
 * {@code fluxnova-engine-plugin-spin:3.1.1} (Global Constraints, Task 7 Step 0b): "platform-internal plugins wiring
 * Fluxnova's own Connect/Spin; Operaton has its own Connect/Spin plugins and bridging these needs the Connect/Spin
 * APIs bridged too, which this plan does not do".
 *
 * <p>Both released, unmodified jars are real test-scope dependencies of this module (never excluded). Their actual
 * {@code ProcessEnginePlugin} implementation classes (confirmed from the released 3.1.1 jars by disassembling them,
 * not guessed): {@code org.finos.fluxnova.connect.plugin.impl.ConnectProcessEnginePlugin} and
 * {@code org.finos.fluxnova.spin.plugin.impl.SpinProcessEnginePlugin}. Each is registered through the real bridge's
 * plugin-list path ({@link FluxnovaBridgePlugin#setForeignPlugins}) and a real Operaton engine is built, so the
 * failure below is observed, not asserted from the research report (Review Focus #5).
 *
 * <p><b>Observed, not guessed</b> (both plugins' real, disassembled {@code preInit} call
 * {@code org.finos.fluxnova.bpm.engine.impl.util.ClassLoaderUtil.getClassloader(Class)} as their very first
 * statement — {@code Connectors.loadConnectors(ClassLoaderUtil.getClassloader(...))} for Connect,
 * {@code ReflectUtil}/{@code ClassLoaderUtil} lookups for Spin): {@code ClassLoaderUtil} is entirely
 * generator-produced ({@code // GENERATED ... do not edit}, {@code bridge-name-map.txt}) with every member a stub
 * ({@code bridge-generator} marks it {@code NOT-IMPLEMENTED}: no verified family calls it, so the generator never
 * had a reason to back it). Registering either plugin and building the engine therefore fails immediately with
 * {@link UnsupportedOperationException} ({@code NotImplemented.of}) naming
 * {@code ClassLoaderUtil#getClassloader} — exactly the shape of gap the reason names: bridging Connect/Spin needs
 * more of the engine-impl surface they touch bridged than this plan backs, and the first member either plugin needs
 * is already missing.
 */
class ConnectAndSpinPluginsRequireTheirOwnSpiTest {

    @Test
    void connectPluginFailsImmediatelyOnTheMissingClassLoaderUtil() {
        assertRegisteringFailsWithClassLoaderUtilNotImplemented("connect", new ConnectProcessEnginePlugin());
    }

    @Test
    void spinPluginFailsImmediatelyOnTheMissingClassLoaderUtil() {
        assertRegisteringFailsWithClassLoaderUtilNotImplemented("spin", new SpinProcessEnginePlugin());
    }

    private static void assertRegisteringFailsWithClassLoaderUtilNotImplemented(
            String prefix, org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEnginePlugin foreignPlugin) {
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(foreignPlugin));

        String name = prefix + "-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(bridge));

        // not a silent no-op: no engine escapes the failed build, and the crash names the real, generated-but-
        // unimplemented member either plugin's preInit needs first
        ProcessEngine[] built = new ProcessEngine[1];
        assertThatThrownBy(() -> built[0] = cfg.buildProcessEngine())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("not implemented in the Fluxnova 7 bridge: ClassLoaderUtil#getClassloader");
        assertThat(built[0]).isNull();
    }
}
