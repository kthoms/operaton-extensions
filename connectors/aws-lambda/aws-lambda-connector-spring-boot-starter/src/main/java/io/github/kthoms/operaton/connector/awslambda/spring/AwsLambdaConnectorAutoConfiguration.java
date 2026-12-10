/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.spring;

import io.github.kthoms.operaton.connector.awslambda.AwsLambdaConnectorPlugin;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import io.github.kthoms.operaton.connector.awslambda.delegate.LambdaInvokeDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Lambda connections from {@code operaton.extensions.connector.aws-lambda.*}, the
 * engine plugin that hands them to the {@code lambda-invoke} connector, and the delegate bean
 * {@code lambdaInvokeDelegate}. Invalid configuration stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(AwsLambdaConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.aws-lambda", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AwsLambdaConnectorProperties.class)
public class AwsLambdaConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public LambdaRegistry lambdaRegistry(AwsLambdaConnectorProperties properties) {
        return new LambdaRegistry(
                properties.getConnections(), properties.getDefaultConnection(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public AwsLambdaConnectorPlugin awsLambdaConnectorPlugin(LambdaRegistry registry) {
        return new AwsLambdaConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public LambdaInvokeDelegate lambdaInvokeDelegate(LambdaRegistry registry) {
        return new LambdaInvokeDelegate(registry);
    }
}
