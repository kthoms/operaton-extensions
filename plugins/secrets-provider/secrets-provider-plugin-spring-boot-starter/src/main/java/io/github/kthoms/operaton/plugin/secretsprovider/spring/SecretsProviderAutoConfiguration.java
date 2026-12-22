/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.spring;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link SecretsProviderPlugin} as a process engine plugin bean (the Operaton Spring Boot starter
 * picks up every {@code ProcessEnginePlugin} bean). Invalid configuration fails the application context at startup.
 * Inject the plugin bean to invalidate cached secrets. Mapping only; no logic.
 */
@AutoConfiguration
@ConditionalOnClass(SecretsProviderPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.plugin.secrets-provider", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SecretsProviderProperties.class)
public class SecretsProviderAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public SecretsProviderPlugin secretsProviderPlugin(SecretsProviderProperties properties) {
        SecretsProviderPlugin plugin = new SecretsProviderPlugin();
        plugin.setProviders(properties.getProviders());
        plugin.setCacheTtl(properties.getCacheTtl());
        plugin.setEnvironmentPrefix(properties.getEnvironment().getPrefix());
        plugin.setDirectoryPath(properties.getDirectory().getPath());
        SecretsProviderProperties.Vault vault = properties.getVault();
        plugin.setVaultAddress(vault.getAddress());
        plugin.setVaultKvMount(vault.getKvMount());
        plugin.setVaultAuthMethod(vault.getAuthMethod());
        plugin.setVaultToken(vault.getToken());
        plugin.setVaultKubernetesRole(vault.getKubernetes().getRole());
        plugin.setVaultKubernetesAuthMount(vault.getKubernetes().getAuthMount());
        plugin.setVaultKubernetesJwtPath(vault.getKubernetes().getJwtPath());
        plugin.setVaultRequestTimeout(vault.getRequestTimeout());
        plugin.setVaultAllowInsecureHttp(vault.isAllowInsecureHttp());
        plugin.validate();
        return plugin;
    }
}
