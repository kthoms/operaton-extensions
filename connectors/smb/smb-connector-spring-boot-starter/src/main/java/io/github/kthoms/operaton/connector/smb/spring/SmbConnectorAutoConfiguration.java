/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb.spring;

import io.github.kthoms.operaton.connector.smb.SmbConnectorPlugin;
import io.github.kthoms.operaton.connector.smb.SmbServerRegistry;
import io.github.kthoms.operaton.connector.smb.delegate.SmbDeleteDelegate;
import io.github.kthoms.operaton.connector.smb.delegate.SmbGetDelegate;
import io.github.kthoms.operaton.connector.smb.delegate.SmbListDelegate;
import io.github.kthoms.operaton.connector.smb.delegate.SmbMkdirDelegate;
import io.github.kthoms.operaton.connector.smb.delegate.SmbMoveDelegate;
import io.github.kthoms.operaton.connector.smb.delegate.SmbPutDelegate;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the SMB servers from {@code operaton.extensions.connector.smb.*}, the engine plugin
 * that hands them to the connectors, the delegate beans ({@code smbPutDelegate}, {@code
 * smbGetDelegate}, {@code smbListDelegate}, {@code smbMoveDelegate}, {@code smbDeleteDelegate},
 * {@code smbMkdirDelegate}) and the inbound pollers. Invalid configuration stops the application
 * at startup.
 */
@AutoConfiguration
@ConditionalOnClass(SmbConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.smb", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SmbConnectorProperties.class)
public class SmbConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public SmbServerRegistry smbServerRegistry(SmbConnectorProperties properties) {
        return new SmbServerRegistry(
                properties.getServers(), properties.getDefaultServer(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbConnectorPlugin smbConnectorPlugin(SmbServerRegistry registry) {
        return new SmbConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbPutDelegate smbPutDelegate(SmbServerRegistry registry) {
        return new SmbPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbGetDelegate smbGetDelegate(SmbServerRegistry registry) {
        return new SmbGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbListDelegate smbListDelegate(SmbServerRegistry registry) {
        return new SmbListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbMoveDelegate smbMoveDelegate(SmbServerRegistry registry) {
        return new SmbMoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbDeleteDelegate smbDeleteDelegate(SmbServerRegistry registry) {
        return new SmbDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbMkdirDelegate smbMkdirDelegate(SmbServerRegistry registry) {
        return new SmbMkdirDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SmbInboundPollers smbInboundPollers(
            SmbServerRegistry registry, SmbConnectorProperties properties, RuntimeService runtimeService) {
        return new SmbInboundPollers(registry, properties, runtimeService);
    }
}
