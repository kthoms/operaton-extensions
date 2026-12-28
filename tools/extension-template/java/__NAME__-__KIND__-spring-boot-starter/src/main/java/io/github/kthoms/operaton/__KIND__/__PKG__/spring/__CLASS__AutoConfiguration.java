/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.__KIND__.__PKG__.spring;

import io.github.kthoms.operaton.__KIND__.__PKG__.__CLASS__Plugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link __CLASS__Plugin} as a bean, configured from {@code
 * operaton.extensions.__KIND__.__NAME__.*}; the Operaton Spring Boot starter adds every {@code
 * ProcessEnginePlugin} bean to the engine. Active as soon as the starter is on the classpath; set
 * {@code operaton.extensions.__KIND__.__NAME__.enabled=false} to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(__CLASS__Plugin.class)
@ConditionalOnProperty(prefix = __CLASS__Properties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(__CLASS__Properties.class)
public class __CLASS__AutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public __CLASS__Plugin __VAR__Plugin(__CLASS__Properties properties) {
        return properties.toPlugin();
    }
}
