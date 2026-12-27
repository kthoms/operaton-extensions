/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.cibsevenbridge.CibsevenBridgePlugin;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;

/**
 * The starter on a real Spring Boot application with Operaton's starter: a CIB seven plugin both listed on the
 * application's bridge plugin and defined as a bean runs once per engine, and the CIB seven views of the engine and its
 * services are beans.
 */
@SpringBootTest(
        classes = StarterTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:cibseven-bridge-starter;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.bpm.job-execution.enabled=false"
        })
class StarterTest {

    /** A CIB seven plugin that counts its {@code preInit} calls. */
    static final class CountingPlugin extends org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin {
        final AtomicInteger preInits = new AtomicInteger();

        @Override
        public void preInit(org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl configuration) {
            preInits.incrementAndGet();
        }
    }

    /** No component scan: the auto-configuration in this package must come in as an auto-configuration. */
    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {
        @Bean
        CountingPlugin countingPlugin() {
            return new CountingPlugin();
        }

        /** The application's own bridge plugin, listing the plugin that is also a bean. */
        @Bean
        CibsevenBridgePlugin cibsevenBridgePlugin(CountingPlugin countingPlugin) {
            CibsevenBridgePlugin bridge = new CibsevenBridgePlugin();
            bridge.setForeignPlugins(List.of(countingPlugin));
            return bridge;
        }
    }

    @Autowired
    CountingPlugin countingPlugin;

    @Autowired
    CibsevenBridgePlugin bridge;

    @Autowired
    ProcessEngine processEngine;

    @Autowired
    org.cibseven.bpm.engine.ProcessEngine foreignEngine;

    @Autowired
    org.cibseven.bpm.engine.RuntimeService foreignRuntimeService;

    @Autowired
    org.cibseven.bpm.engine.IdentityService foreignIdentityService;

    @Test
    void pluginFromListAndBeanRunsOncePerEngine() {
        assertThat(bridge.getForeignPlugins()).containsExactly(countingPlugin);
        assertThat(countingPlugin.preInits).as("the application's engine").hasValue(1);

        StandaloneInMemProcessEngineConfiguration second = new StandaloneInMemProcessEngineConfiguration();
        second.setProcessEngineName("cibseven-bridge-starter-second");
        second.setJdbcUrl("jdbc:h2:mem:cibseven-bridge-starter-second;DB_CLOSE_DELAY=1000");
        second.setJobExecutorActivate(false);
        second.setProcessEnginePlugins(List.of(bridge));
        ProcessEngine secondEngine = second.buildProcessEngine();
        try {
            assertThat(countingPlugin.preInits)
                    .as("one more engine, one more run")
                    .hasValue(2);
        } finally {
            secondEngine.close();
        }
    }

    @Test
    void theCibSevenViewsOfTheEngineAndItsServicesAreBeans() {
        assertThat(((Adapter<?>) foreignEngine).unwrap()).isSameAs(processEngine);
        assertThat(foreignEngine.getName()).isEqualTo(processEngine.getName());
        assertThat(((Adapter<?>) foreignRuntimeService).unwrap()).isSameAs(processEngine.getRuntimeService());
        assertThat(foreignIdentityService.createUserQuery().count())
                .isEqualTo(processEngine.getIdentityService().createUserQuery().count());
    }
}
