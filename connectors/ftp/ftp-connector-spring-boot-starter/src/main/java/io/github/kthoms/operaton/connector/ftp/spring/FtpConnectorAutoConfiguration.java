/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.spring;

import io.github.kthoms.operaton.connector.ftp.FtpConnectorPlugin;
import io.github.kthoms.operaton.connector.ftp.FtpServerRegistry;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpDeleteDelegate;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpGetDelegate;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpListDelegate;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpMkdirDelegate;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpMoveDelegate;
import io.github.kthoms.operaton.connector.ftp.delegate.FtpPutDelegate;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the FTP servers from {@code operaton.extensions.connector.ftp.*}, the engine plugin
 * that hands them to the connectors, the delegate beans ({@code ftpPutDelegate}, {@code
 * ftpGetDelegate}, {@code ftpListDelegate}, {@code ftpMoveDelegate}, {@code ftpDeleteDelegate},
 * {@code ftpMkdirDelegate}) and the inbound pollers. Invalid configuration stops the application
 * at startup.
 */
@AutoConfiguration
@ConditionalOnClass(FtpConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.ftp", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(FtpConnectorProperties.class)
public class FtpConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public FtpServerRegistry ftpServerRegistry(FtpConnectorProperties properties) {
        return new FtpServerRegistry(
                properties.getServers(), properties.getDefaultServer(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpConnectorPlugin ftpConnectorPlugin(FtpServerRegistry registry) {
        return new FtpConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpPutDelegate ftpPutDelegate(FtpServerRegistry registry) {
        return new FtpPutDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpGetDelegate ftpGetDelegate(FtpServerRegistry registry) {
        return new FtpGetDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpListDelegate ftpListDelegate(FtpServerRegistry registry) {
        return new FtpListDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpMoveDelegate ftpMoveDelegate(FtpServerRegistry registry) {
        return new FtpMoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpDeleteDelegate ftpDeleteDelegate(FtpServerRegistry registry) {
        return new FtpDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpMkdirDelegate ftpMkdirDelegate(FtpServerRegistry registry) {
        return new FtpMkdirDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public FtpInboundPollers ftpInboundPollers(
            FtpServerRegistry registry, FtpConnectorProperties properties, RuntimeService runtimeService) {
        return new FtpInboundPollers(registry, properties, runtimeService);
    }
}
