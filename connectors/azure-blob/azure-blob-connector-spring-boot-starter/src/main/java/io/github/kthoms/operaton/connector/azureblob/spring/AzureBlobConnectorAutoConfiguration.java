/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.spring;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorPlugin;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobCopyDelegate;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobDeleteDelegate;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobGetDelegate;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobListDelegate;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobPutDelegate;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobSasDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Azure Blob store from {@code operaton.extensions.connector.azure-blob.*}, the engine plugin that
 * hands them to the connectors, and the delegate beans {@code azureBlobPutDelegate}, {@code
 * azureBlobGetDelegate}, {@code azureBlobListDelegate}, {@code azureBlobCopyDelegate}, {@code azureBlobDeleteDelegate} and
 * {@code azureBlobSasDelegate}. Active whenever the starter is on the classpath: without at least one
 * store, or with an invalid one, the application refuses to start. Set {@code
 * operaton.extensions.connector.azure-blob.enabled=false} to keep the jar without stores.
 */
@AutoConfiguration
@ConditionalOnClass(AzureBlobConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.azure-blob", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(AzureBlobConnectorProperties.class)
public class AzureBlobConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public AzureBlobStoreRegistry azureBlobStoreRegistry(AzureBlobConnectorProperties properties) {
        return new AzureBlobStoreRegistry(
                properties.getStores(), properties.getDefaultStore(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobConnectorPlugin azureBlobConnectorPlugin(AzureBlobStoreRegistry registry) {
        return new AzureBlobConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobPutDelegate azureBlobPutDelegate(AzureBlobStoreRegistry registry) {
        return new AzureBlobPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobGetDelegate azureBlobGetDelegate(AzureBlobStoreRegistry registry) {
        return new AzureBlobGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobListDelegate azureBlobListDelegate(AzureBlobStoreRegistry registry) {
        return new AzureBlobListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobCopyDelegate azureBlobCopyDelegate(AzureBlobStoreRegistry registry) {
        return new AzureBlobCopyDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobDeleteDelegate azureBlobDeleteDelegate(AzureBlobStoreRegistry registry) {
        return new AzureBlobDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public AzureBlobSasDelegate azureBlobSasDelegate(AzureBlobStoreRegistry registry) {
        return new AzureBlobSasDelegate(registry);
    }
}
