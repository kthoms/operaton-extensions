/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.spring;

import io.github.kthoms.operaton.connector.spreadsheet.SpreadsheetConnectorPlugin;
import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetDelegate;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the spreadsheet connector: the {@link SpreadsheetConnectorPlugin} (a process engine plugin, picked up by
 * the Operaton starter), the {@code spreadsheet} delegate bean and the {@link SpreadsheetService}. Switched off with
 * {@code operaton.extensions.connector.spreadsheet.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(SpreadsheetConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.spreadsheet", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(SpreadsheetConnectorProperties.class)
public class SpreadsheetConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    SpreadsheetConnectorPlugin spreadsheetConnectorPlugin(SpreadsheetConnectorProperties properties) {
        SpreadsheetConnectorPlugin plugin = new SpreadsheetConnectorPlugin();
        plugin.setMaxDocumentBytes(properties.getMaxDocumentSize().toBytes());
        plugin.setMaxRows(properties.getMaxRows());
        plugin.setMaxColumns(properties.getMaxColumns());
        plugin.setMaxCellLength(properties.getMaxCellLength());
        plugin.setMaxUncompressedBytes(properties.getMaxUncompressedSize().toBytes());
        plugin.setMaxZipEntries(properties.getMaxZipEntries());
        plugin.setMaxCells(properties.getMaxCells());
        plugin.setParseTimeoutMillis(properties.getParseTimeout().toMillis());
        plugin.setMaxConcurrentParses(properties.getMaxConcurrentParses());
        // Spring resolves ${spreadsheet} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    @Bean(name = SpreadsheetConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = SpreadsheetConnectorPlugin.DELEGATE_BEAN)
    SpreadsheetDelegate spreadsheet(SpreadsheetConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    /**
     * The plugin owns the service and closes it in {@code SpreadsheetConnectorPlugin#close()}. Spring would otherwise
     * infer {@code close()} as the destroy method of this {@link AutoCloseable} bean and close the service before the
     * engine and its job executor stop, so that running jobs failed with "service is closed".
     */
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    SpreadsheetService spreadsheetService(SpreadsheetConnectorPlugin plugin) {
        return plugin.getService();
    }
}
