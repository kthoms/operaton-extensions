/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.spring;

import io.github.kthoms.operaton.connector.datatransform.DataTransformConnectorPlugin;
import io.github.kthoms.operaton.connector.datatransform.connector.DataTransformDelegate;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformService;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the data transform connector: the {@link DataTransformConnectorPlugin} (a process engine plugin, picked up
 * by the Operaton starter), the {@code dataTransform} delegate bean and the {@link DataTransformService}. Switched off
 * with {@code operaton.extensions.connector.data-transform.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(DataTransformConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.data-transform", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(DataTransformConnectorProperties.class)
public class DataTransformConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    DataTransformConnectorPlugin dataTransformConnectorPlugin(DataTransformConnectorProperties properties) {
        DataTransformConnectorPlugin plugin = new DataTransformConnectorPlugin();
        plugin.setMaxInputBytes(properties.getMaxInputSize().toBytes());
        plugin.setMaxOutputBytes(properties.getMaxOutputSize().toBytes());
        plugin.setMaxExpressionBytes(
                Math.toIntExact(properties.getMaxExpressionSize().toBytes()));
        plugin.setMaxEvaluationTimeMillis(properties.getMaxEvaluationTime().toMillis());
        plugin.setMaxRecursionDepth(properties.getMaxRecursionDepth());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        plugin.setExpressionSources(properties.getExpressionSources().stream()
                .map(source -> source.name().toLowerCase(java.util.Locale.ROOT))
                .collect(Collectors.joining(",")));
        // Spring resolves ${dataTransform} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    @Bean(name = DataTransformConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = DataTransformConnectorPlugin.DELEGATE_BEAN)
    DataTransformDelegate dataTransform(DataTransformConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    @Bean
    @ConditionalOnMissingBean
    DataTransformService dataTransformService(DataTransformConnectorPlugin plugin) {
        return plugin.getService();
    }
}
