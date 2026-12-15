/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.spring;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectorPlugin;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbDeleteDelegate;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbGetDelegate;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbPutDelegate;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbQueryDelegate;
import io.github.kthoms.operaton.connector.awsdynamodb.delegate.DynamoDbUpdateDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the DynamoDB connections from {@code operaton.extensions.connector.aws-dynamodb.*}, the engine plugin
 * that hands them to the connectors, and the delegate beans {@code dynamoDbGetDelegate}, {@code
 * dynamoDbPutDelegate}, {@code dynamoDbUpdateDelegate}, {@code dynamoDbQueryDelegate} and {@code
 * dynamoDbDeleteDelegate}. Active unless {@code enabled=false}; without a connection or with an invalid one the
 * application refuses to start.
 */
@AutoConfiguration
@ConditionalOnClass(DynamoDbConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.aws-dynamodb", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(DynamoDbConnectorProperties.class)
public class DynamoDbConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public DynamoDbConnectionRegistry dynamoDbConnectionRegistry(DynamoDbConnectorProperties properties) {
        return new DynamoDbConnectionRegistry(
                properties.getConnections(), properties.getDefaultConnection(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public DynamoDbConnectorPlugin dynamoDbConnectorPlugin(DynamoDbConnectionRegistry registry) {
        return new DynamoDbConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DynamoDbGetDelegate dynamoDbGetDelegate(DynamoDbConnectionRegistry registry) {
        return new DynamoDbGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DynamoDbPutDelegate dynamoDbPutDelegate(DynamoDbConnectionRegistry registry) {
        return new DynamoDbPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DynamoDbUpdateDelegate dynamoDbUpdateDelegate(DynamoDbConnectionRegistry registry) {
        return new DynamoDbUpdateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DynamoDbQueryDelegate dynamoDbQueryDelegate(DynamoDbConnectionRegistry registry) {
        return new DynamoDbQueryDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public DynamoDbDeleteDelegate dynamoDbDeleteDelegate(DynamoDbConnectionRegistry registry) {
        return new DynamoDbDeleteDelegate(registry);
    }
}
