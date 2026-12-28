/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The extension's Spring Boot 3 starter ({@code camunda-process-test-coverage-starter-platform-7}: an
 * auto-configuration
 * list naming {@code ProcessEngineCoverageConfiguration} of the spring-test artifact) on Spring Boot 4: it is active,
 * and the engine of the application carries the extension's parse listener and compensation handler; with its
 * auto-configuration excluded (the starter has no enabling property of its own: Spring Boot's own
 * {@code spring.autoconfigure.exclude} is the switch) its beans are absent and the engine is untouched.
 */
class CoverageStarterTest {

    private static final String CONFIGURATION =
            "org.camunda.community.process_test_coverage.spring_test.platform7.ProcessEngineCoverageConfiguration";

    /**
     * The bean method {@code camundaConfiguration} returns an anonymous subclass of the starter's configuration base.
     */
    private static final String CONFIGURATION_BEAN = CONFIGURATION + "$camundaConfiguration$1";

    private static final String PROPERTIES =
            "org.camunda.community.process_test_coverage.spring_test.common.ProcessEngineCoverageProperties";

    /** The bridge's adapters of a Camunda 7 parse listener and event handler into Operaton's engine. */
    private static final String PARSE_LISTENER_ADAPTER =
            "io.github.kthoms.operaton.plugin.camundabridge.core.reverse.BpmnParseListenerReverse";

    private static final String EVENT_HANDLER_ADAPTER =
            "io.github.kthoms.operaton.plugin.camundabridge.core.reverse.EventHandlerReverse";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class App {}

    @Test
    void starterIsActiveWithItsExactBeanClassAndInstallsCoverageInTheEngine() throws ClassNotFoundException {
        try (ConfigurableApplicationContext context = run()) {
            assertThat(context.getBean("camundaConfiguration")).isExactlyInstanceOf(Class.forName(CONFIGURATION_BEAN));
            assertThat(context.getBean(Class.forName(CONFIGURATION))).isNotNull();
            assertThat(context.getBean("defaultCoverageProperties")).isExactlyInstanceOf(Class.forName(PROPERTIES));

            ProcessEngineConfigurationImpl engine = context.getBean(ProcessEngineConfigurationImpl.class);
            assertThat(engine.getCustomPostBPMNParseListeners())
                    .extracting(listener -> listener.getClass().getName())
                    .contains(PARSE_LISTENER_ADAPTER);
            assertThat(engine.getEventHandler("compensate").getClass().getName())
                    .isEqualTo(EVENT_HANDLER_ADAPTER);
        }
    }

    @Test
    void starterIsAbsentWhenItsAutoConfigurationIsExcluded() throws ClassNotFoundException {
        try (ConfigurableApplicationContext context = run("spring.autoconfigure.exclude=" + CONFIGURATION)) {
            assertThat(context.containsBean("camundaConfiguration")).isFalse();
            assertThat(context.containsBean("defaultCoverageProperties")).isFalse();
            assertThat(context.getBeansOfType(Class.forName(CONFIGURATION))).isEmpty();
            assertThat(context.getBeansOfType(Class.forName(PROPERTIES))).isEmpty();

            ProcessEngineConfigurationImpl engine = context.getBean(ProcessEngineConfigurationImpl.class);
            assertThat(engine.getCustomPostBPMNParseListeners())
                    .extracting(listener -> listener.getClass().getName())
                    .doesNotContain(PARSE_LISTENER_ADAPTER);
            assertThat(engine.getEventHandler("compensate"))
                    .isExactlyInstanceOf(org.operaton.bpm.engine.impl.event.CompensationEventHandler.class);
        }
    }

    private static ConfigurableApplicationContext run(String... properties) {
        String name = "cb-coverage-starter-" + UUID.randomUUID();
        SpringApplication application = new SpringApplication(App.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setDefaultProperties(Map.of(
                "spring.datasource.url", "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1",
                "operaton.bpm.process-engine-name", name.replace("-", ""),
                "operaton.bpm.database.schema-update", "true",
                "operaton.bpm.job-execution.enabled", "false",
                "operaton.bpm.auto-deployment-enabled", "false",
                "operaton.bpm.generic-properties.properties.enforce-history-time-to-live", "false"));
        String[] arguments = Arrays.stream(properties).map(p -> "--" + p).toArray(String[]::new);
        return application.run(arguments);
    }
}
