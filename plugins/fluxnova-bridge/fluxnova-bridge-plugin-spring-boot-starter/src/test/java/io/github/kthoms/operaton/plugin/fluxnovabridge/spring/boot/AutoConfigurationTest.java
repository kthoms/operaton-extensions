/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** The auto-configuration without an engine: the bridge plugin bean, the plugin beans it collects, the switch. */
class AutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(FluxnovaBridgeAutoConfiguration.class));

    @Test
    void aBridgePluginBeanCollectsEveryFluxnovaPluginBean() {
        StarterTest.CountingPlugin first = new StarterTest.CountingPlugin();
        StarterTest.CountingPlugin second = new StarterTest.CountingPlugin();
        runner.withBean("first", StarterTest.CountingPlugin.class, () -> first)
                .withBean("second", StarterTest.CountingPlugin.class, () -> second)
                .run(context -> {
                    assertThat(context).hasSingleBean(FluxnovaBridgePlugin.class);
                    assertThat(context.getBean(FluxnovaBridgePlugin.class).getClass())
                            .isEqualTo(FluxnovaBridgePlugin.class);
                    assertThat(context).hasSingleBean(ForeignPluginBeans.class);
                    assertThat(context.getBean(FluxnovaBridgePlugin.class).getForeignPlugins())
                            .containsExactlyInAnyOrder(first, second);
                    assertThat(context).doesNotHaveBean(org.finos.fluxnova.bpm.engine.ProcessEngine.class);
                });
    }

    private static org.operaton.bpm.engine.ProcessEngine engine(String name) {
        org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration cfg =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setJobExecutorActivate(false);
        return cfg.buildProcessEngine();
    }

    /** Two real engines as beans; the context closes them (an engine bean's {@code close} is its destroy method). */
    @Test
    void twoEngineBeansDefineNoFluxnovaViewsUnlessOneIsPrimary() {
        runner.withBean("first", org.operaton.bpm.engine.ProcessEngine.class, () -> engine("starter-two-a1"))
                .withBean("second", org.operaton.bpm.engine.ProcessEngine.class, () -> engine("starter-two-a2"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(org.finos.fluxnova.bpm.engine.ProcessEngine.class);
                    assertThat(context).doesNotHaveBean(org.finos.fluxnova.bpm.engine.RuntimeService.class);
                });
        runner.withBean(
                        "first",
                        org.operaton.bpm.engine.ProcessEngine.class,
                        () -> engine("starter-two-b1"),
                        definition -> definition.setPrimary(true))
                .withBean("second", org.operaton.bpm.engine.ProcessEngine.class, () -> engine("starter-two-b2"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(org.finos.fluxnova.bpm.engine.ProcessEngine.class)
                                    .getName())
                            .isEqualTo("starter-two-b1");
                    assertThat(context).hasSingleBean(org.finos.fluxnova.bpm.engine.RuntimeService.class);
                });
    }

    @Test
    void offWhenDisabled() {
        runner.withPropertyValues("operaton.extensions.plugin.fluxnova-bridge.enabled=false")
                .withBean("engine", org.operaton.bpm.engine.ProcessEngine.class, () -> engine("starter-off"))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(FluxnovaBridgePlugin.class);
                    assertThat(context).doesNotHaveBean(ForeignPluginBeans.class);
                    assertThat(context).doesNotHaveBean(org.finos.fluxnova.bpm.engine.ProcessEngine.class);
                    assertThat(context).doesNotHaveBean(org.finos.fluxnova.bpm.engine.RuntimeService.class);
                });
    }
}
