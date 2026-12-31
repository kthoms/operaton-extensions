/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.spring;

import io.github.kthoms.operaton.connector.spreadsheet.SpreadsheetConnectorPlugin;
import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetDelegate;
import io.github.kthoms.operaton.connector.spreadsheet.document.Settings;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService;
import java.time.Duration;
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
        plugin.setParseTimeoutMillis(parseTimeoutMillis(properties.getParseTimeout()));
        if (properties.getMaxConcurrentParses() < 1
                || properties.getMaxConcurrentParses() > Settings.MAX_CONCURRENT_PARSES_LIMIT) {
            throw new IllegalArgumentException("max-concurrent-parses must be between 1 and %d, got %d"
                    .formatted(Settings.MAX_CONCURRENT_PARSES_LIMIT, properties.getMaxConcurrentParses()));
        }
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

    /**
     * The parse timeout in milliseconds. A missing or sub-millisecond value stops the startup with a message that
     * names the property; a duration beyond what a {@code long} of milliseconds holds saturates.
     */
    static long parseTimeoutMillis(Duration timeout) {
        if (timeout == null) {
            throw new IllegalArgumentException("parse-timeout must be set");
        }
        if (timeout.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("parse-timeout must be at least 1 ms, got " + timeout);
        }
        try {
            return timeout.toMillis();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }
}
