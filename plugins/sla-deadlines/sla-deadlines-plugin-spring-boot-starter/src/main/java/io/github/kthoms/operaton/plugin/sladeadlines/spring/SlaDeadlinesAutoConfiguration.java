/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.spring;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesPlugin;
import io.github.kthoms.operaton.plugin.sladeadlines.metrics.MicrometerSlaBreachListener;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the {@link SlaDeadlinesPlugin} as a bean; the Operaton Spring Boot starter adds every
 * {@code ProcessEnginePlugin} bean to the engine. Every {@link SlaBreachListener} bean receives the breaches; the beans
 * are looked up when a breach happens, not when the plugin is created, so a listener may use the engine's services
 * without a circular bean dependency. When
 * Micrometer and a {@link MeterRegistry} bean exist, a {@link MicrometerSlaBreachListener} counts the breaches in that
 * registry (the one the {@code micrometer-metrics} plugin uses too); without Micrometer nothing changes.
 *
 * <p>The plugin bean is always registered, also with {@code operaton.extensions.plugin.sla-deadlines.enabled=false}:
 * that maps to the plugin's quiet mode. A plugin that is not registered has no job handler, so breach jobs that exist
 * would fail with an incident. This is a deliberate difference from the on/off switch of the other starters.
 */
@AutoConfiguration(
        afterName = {
            "org.springframework.boot.micrometer.metrics.autoconfigure.CompositeMeterRegistryAutoConfiguration",
            "org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration"
        })
@ConditionalOnClass(SlaDeadlinesPlugin.class)
@EnableConfigurationProperties(SlaDeadlinesProperties.class)
public class SlaDeadlinesAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public SlaDeadlinesPlugin slaDeadlinesPlugin(
            SlaDeadlinesProperties properties, ObjectProvider<SlaBreachListener> listeners) {
        SlaDeadlinesPlugin plugin = new SlaDeadlinesPlugin();
        plugin.setEnabled(properties.isEnabled());
        plugin.setLogBreaches(properties.isLogBreaches());
        for (Map.Entry<String, String> entry : properties.getDefaultSla().entrySet()) {
            try {
                plugin.addDefaultSla(entry.getKey(), entry.getValue());
            } catch (SlaDeadlinesException e) {
                throw new IllegalArgumentException(
                        SlaDeadlinesProperties.PREFIX + ".default-sla[" + entry.getKey() + "] is invalid: "
                                + e.getMessage(),
                        e);
            }
        }
        plugin.addBreachListener(new BeanBreachListeners(listeners));
        return plugin;
    }

    /** Only loaded when Micrometer is on the classpath. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(MeterRegistry.class)
    @ConditionalOnProperty(
            prefix = SlaDeadlinesProperties.PREFIX,
            name = "metrics-enabled",
            havingValue = "true",
            matchIfMissing = true)
    static class MicrometerConfiguration {

        @Bean
        @ConditionalOnBean(MeterRegistry.class)
        @ConditionalOnMissingBean
        MicrometerSlaBreachListener micrometerSlaBreachListener(MeterRegistry registry) {
            return new MicrometerSlaBreachListener(registry);
        }
    }
}
