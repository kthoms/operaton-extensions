/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.spring;

import io.github.kthoms.operaton.connector.ssh.SshConnectorPlugin;
import io.github.kthoms.operaton.connector.ssh.SshServerRegistry;
import io.github.kthoms.operaton.connector.ssh.delegate.SshExecDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the SSH servers from {@code operaton.extensions.connector.ssh.*}, the engine plugin that
 * hands them to the {@code ssh-exec} connector, and the delegate bean {@code sshExecDelegate}.
 * Invalid configuration stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(SshConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.ssh", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SshConnectorProperties.class)
public class SshConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public SshServerRegistry sshServerRegistry(SshConnectorProperties properties) {
        return new SshServerRegistry(
                properties.getServers(), properties.getDefaultServer(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public SshConnectorPlugin sshConnectorPlugin(SshServerRegistry registry) {
        return new SshConnectorPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public SshExecDelegate sshExecDelegate(SshServerRegistry registry) {
        return new SshExecDelegate(registry);
    }
}
