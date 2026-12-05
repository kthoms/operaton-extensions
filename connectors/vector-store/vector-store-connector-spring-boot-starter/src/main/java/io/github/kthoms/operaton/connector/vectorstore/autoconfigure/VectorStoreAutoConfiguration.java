/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.autoconfigure;

import io.github.kthoms.operaton.connector.vectorstore.VectorStorePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link VectorStorePlugin} as a {@link ProcessEnginePlugin} bean, which the Operaton
 * Spring Boot starter adds to the engine. Embedding models and stores come from
 * {@link VectorStoreProperties}; the plugin validates them when the engine starts, so an invalid value
 * stops the application from starting. The Connect plugin is registered by the Operaton starter when
 * {@code operaton-engine-plugin-connect} is on the class path.
 */
@AutoConfiguration(beforeName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(ProcessEnginePlugin.class)
@ConditionalOnProperty(prefix = VectorStoreProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(VectorStoreProperties.class)
public class VectorStoreAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public VectorStorePlugin vectorStorePlugin(VectorStoreProperties properties) {
        VectorStorePlugin plugin = new VectorStorePlugin();
        plugin.setEmbeddingModels(properties.getEmbeddingModels());
        plugin.setStores(properties.getStores());
        plugin.setDefaultStore(properties.getDefaultStore());
        plugin.setMaxDocumentBytes(properties.getMaxDocumentBytes());
        plugin.setMaxChunksPerDocument(properties.getMaxChunksPerDocument());
        plugin.setMaxQueryLength(properties.getMaxQueryLength());
        plugin.setMaxSearchResults(properties.getMaxSearchResults());
        plugin.setDefaultChunkSize(properties.getDefaultChunkSize());
        plugin.setDefaultChunkOverlap(properties.getDefaultChunkOverlap());
        return plugin;
    }
}
