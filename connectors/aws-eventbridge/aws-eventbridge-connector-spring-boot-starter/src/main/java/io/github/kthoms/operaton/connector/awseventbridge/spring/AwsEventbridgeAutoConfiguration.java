/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.spring;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgePlugin;
import io.github.kthoms.operaton.connector.awseventbridge.delegate.PutEventsDelegate;
import io.github.kthoms.operaton.connector.awseventbridge.delegate.ScheduleDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link AwsEventbridgePlugin} as a bean, configured from {@code
 * operaton.extensions.connector.aws-eventbridge.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.connector.aws-eventbridge.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(AwsEventbridgePlugin.class)
@ConditionalOnProperty(prefix = AwsEventbridgeProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AwsEventbridgeProperties.class)
public class AwsEventbridgeAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public AwsEventbridgePlugin awsEventbridgePlugin(AwsEventbridgeProperties properties) {
        return properties.toPlugin();
    }

    /** The delegate bean for {@code operaton:delegateExpression="${eventbridgePutEvents}"}; finds the settings through the engine. */
    @Bean(name = AwsEventbridgePlugin.PUT_EVENTS_BEAN)
    @ConditionalOnMissingBean(name = AwsEventbridgePlugin.PUT_EVENTS_BEAN)
    public PutEventsDelegate eventbridgePutEvents() {
        return new PutEventsDelegate();
    }

    /** The delegate bean for {@code operaton:delegateExpression="${eventbridgeSchedule}"}. */
    @Bean(name = AwsEventbridgePlugin.SCHEDULE_BEAN)
    @ConditionalOnMissingBean(name = AwsEventbridgePlugin.SCHEDULE_BEAN)
    public ScheduleDelegate eventbridgeSchedule() {
        return new ScheduleDelegate();
    }
}
