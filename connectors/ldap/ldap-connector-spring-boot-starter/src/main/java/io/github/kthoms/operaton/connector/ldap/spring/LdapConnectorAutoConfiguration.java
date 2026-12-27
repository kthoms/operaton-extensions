/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.spring;

import io.github.kthoms.operaton.connector.ldap.LdapConnectionRegistry;
import io.github.kthoms.operaton.connector.ldap.LdapConnectorPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the LDAP connector's {@link LdapConnectorPlugin} as a process engine plugin (the Operaton Spring Boot
 * starter applies every {@code ProcessEnginePlugin} bean) and builds the connections from
 * {@link LdapConnectorProperties}. The registry bean closes its pools when the application context closes.
 */
@AutoConfiguration
@ConditionalOnClass(LdapConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.ldap", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(LdapConnectorProperties.class)
public class LdapConnectorAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public LdapConnectionRegistry ldapConnectionRegistry(LdapConnectorProperties properties) {
        return new LdapConnectionRegistry(properties.getConnections());
    }

    @Bean
    @ConditionalOnMissingBean
    public LdapConnectorPlugin ldapConnectorPlugin(LdapConnectionRegistry registry) {
        return new LdapConnectorPlugin(registry);
    }
}
