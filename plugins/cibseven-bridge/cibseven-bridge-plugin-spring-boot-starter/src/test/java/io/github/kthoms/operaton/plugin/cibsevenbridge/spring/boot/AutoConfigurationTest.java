/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The auto-configuration without an engine: the bridge plugin bean, the plugin beans it collects, the switch. */
class AutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CibsevenBridgeAutoConfiguration.class));

    @Test
    void aBridgePluginBeanCollectsEveryCibSevenPluginBean() {
        StarterTest.CountingPlugin first = new StarterTest.CountingPlugin();
        StarterTest.CountingPlugin second = new StarterTest.CountingPlugin();
        runner.withBean("first", StarterTest.CountingPlugin.class, () -> first)
                .withBean("second", StarterTest.CountingPlugin.class, () -> second)
                .run(context -> {
                    assertThat(context).hasSingleBean(CibsevenBridgePlugin.class);
                    assertThat(context.getBean(CibsevenBridgePlugin.class).getForeignPlugins())
                            .containsExactlyInAnyOrder(first, second);
                    assertThat(context).doesNotHaveBean(org.cibseven.bpm.engine.ProcessEngine.class);
                });
    }

    @Test
    void offWhenDisabled() {
        runner.withPropertyValues("operaton.extensions.plugin.cibseven-bridge.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(CibsevenBridgePlugin.class));
    }
}
