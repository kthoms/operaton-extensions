/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.spring;

import io.github.kthoms.operaton.connector.sftp.SftpConnectorPlugin;
import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpDeleteDelegate;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpGetDelegate;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpListDelegate;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpMkdirDelegate;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpMoveDelegate;
import io.github.kthoms.operaton.connector.sftp.delegate.SftpPutDelegate;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the SFTP servers from {@code operaton.extensions.connector.sftp.*}, the engine plugin
 * that hands them to the connectors, the delegate beans ({@code sftpPutDelegate}, {@code
 * sftpGetDelegate}, {@code sftpListDelegate}, {@code sftpMoveDelegate}, {@code sftpDeleteDelegate},
 * {@code sftpMkdirDelegate}) and the inbound pollers. Invalid configuration stops the application
 * at startup.
 */
@AutoConfiguration
@ConditionalOnClass(SftpConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.sftp", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SftpConnectorProperties.class)
public class SftpConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public SftpServerRegistry sftpServerRegistry(SftpConnectorProperties properties) {
        return new SftpServerRegistry(
                properties.getServers(), properties.getDefaultServer(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpConnectorPlugin sftpConnectorPlugin(SftpServerRegistry registry) {
        return new SftpConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpPutDelegate sftpPutDelegate(SftpServerRegistry registry) {
        return new SftpPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpGetDelegate sftpGetDelegate(SftpServerRegistry registry) {
        return new SftpGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpListDelegate sftpListDelegate(SftpServerRegistry registry) {
        return new SftpListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpMoveDelegate sftpMoveDelegate(SftpServerRegistry registry) {
        return new SftpMoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpDeleteDelegate sftpDeleteDelegate(SftpServerRegistry registry) {
        return new SftpDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpMkdirDelegate sftpMkdirDelegate(SftpServerRegistry registry) {
        return new SftpMkdirDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SftpInboundPollers sftpInboundPollers(
            SftpServerRegistry registry, SftpConnectorProperties properties, RuntimeService runtimeService) {
        return new SftpInboundPollers(registry, properties, runtimeService);
    }
}
