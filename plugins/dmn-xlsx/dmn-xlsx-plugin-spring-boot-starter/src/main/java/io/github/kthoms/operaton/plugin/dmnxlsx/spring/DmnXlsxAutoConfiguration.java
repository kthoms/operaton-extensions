/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.spring;

import io.github.kthoms.operaton.plugin.dmnxlsx.XlsxDmnPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the {@link XlsxDmnPlugin} as a bean; the Operaton Spring Boot starter adds every
 * {@code ProcessEnginePlugin} bean to the engine. Set {@code operaton.extensions.plugin.dmn-xlsx.enabled=false}
 * to switch it off.
 */
@AutoConfiguration
@ConditionalOnClass(XlsxDmnPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.dmn-xlsx",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(DmnXlsxProperties.class)
public class DmnXlsxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public XlsxDmnPlugin xlsxDmnPlugin(DmnXlsxProperties properties) {
        XlsxDmnPlugin plugin = new XlsxDmnPlugin();
        plugin.setResourceSuffix(properties.getResourceSuffix());
        plugin.setHistoryTimeToLive(properties.getHistoryTimeToLive());
        plugin.setLayout(properties.getLayout());
        plugin.setMaxWorkbookBytes(properties.getMaxWorkbookBytes());
        return plugin;
    }
}
