/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.spring;

import io.github.kthoms.operaton.connector.jwt.JwtKeyRegistry;
import io.github.kthoms.operaton.connector.jwt.JwtPlugin;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtDecodeDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtDecryptDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtEncryptDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtSignDelegate;
import io.github.kthoms.operaton.connector.jwt.delegate.JwtVerifyDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the JWT keys from {@code operaton.extensions.connector.jwt.*}, the engine plugin that
 * hands them to the {@code jwt-*} connectors, and the delegate beans {@code jwtSignDelegate}, {@code
 * jwtVerifyDelegate}, {@code jwtEncryptDelegate}, {@code jwtDecryptDelegate} and {@code
 * jwtDecodeDelegate}. Active as soon as the starter is on the classpath; an invalid key configuration
 * stops the application at startup. Set {@code operaton.extensions.connector.jwt.enabled=false} to
 * switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(JwtPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.jwt", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(JwtProperties.class)
public class JwtAutoConfiguration {

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public JwtKeyRegistry jwtKeyRegistry(JwtProperties properties) {
        return new JwtKeyRegistry(
                properties.getKeys(), properties.getDefaultKey(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtPlugin jwtPlugin(JwtKeyRegistry registry) {
        return new JwtPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtSignDelegate jwtSignDelegate(JwtKeyRegistry registry) {
        return new JwtSignDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtVerifyDelegate jwtVerifyDelegate(JwtKeyRegistry registry) {
        return new JwtVerifyDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtEncryptDelegate jwtEncryptDelegate(JwtKeyRegistry registry) {
        return new JwtEncryptDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtDecryptDelegate jwtDecryptDelegate(JwtKeyRegistry registry) {
        return new JwtDecryptDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtDecodeDelegate jwtDecodeDelegate(JwtKeyRegistry registry) {
        return new JwtDecodeDelegate(registry);
    }
}
