/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.spring;

import io.github.kthoms.operaton.connector.gcs.GcsConnectorPlugin;
import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsCopyDelegate;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsDeleteDelegate;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsGetDelegate;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsListDelegate;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsPutDelegate;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsSignedUrlDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Google Cloud Storage store from {@code operaton.extensions.connector.gcs.*}, the engine plugin that
 * hands them to the connectors, and the delegate beans {@code gcsPutDelegate}, {@code
 * gcsGetDelegate}, {@code gcsListDelegate}, {@code gcsCopyDelegate}, {@code gcsDeleteDelegate} and
 * {@code gcsSignedUrlDelegate}. Active whenever the starter is on the classpath: without at least one
 * store, or with an invalid one, the application refuses to start. Set {@code
 * operaton.extensions.connector.gcs.enabled=false} to keep the jar without stores.
 */
@AutoConfiguration
@ConditionalOnClass(GcsConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.gcs", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GcsConnectorProperties.class)
public class GcsConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GcsStoreRegistry gcsStoreRegistry(GcsConnectorProperties properties) {
        return new GcsStoreRegistry(
                properties.getStores(), properties.getDefaultStore(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsConnectorPlugin gcsConnectorPlugin(GcsStoreRegistry registry) {
        return new GcsConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsPutDelegate gcsPutDelegate(GcsStoreRegistry registry) {
        return new GcsPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsGetDelegate gcsGetDelegate(GcsStoreRegistry registry) {
        return new GcsGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsListDelegate gcsListDelegate(GcsStoreRegistry registry) {
        return new GcsListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsCopyDelegate gcsCopyDelegate(GcsStoreRegistry registry) {
        return new GcsCopyDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsDeleteDelegate gcsDeleteDelegate(GcsStoreRegistry registry) {
        return new GcsDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public GcsSignedUrlDelegate gcsSignedUrlDelegate(GcsStoreRegistry registry) {
        return new GcsSignedUrlDelegate(registry);
    }
}
