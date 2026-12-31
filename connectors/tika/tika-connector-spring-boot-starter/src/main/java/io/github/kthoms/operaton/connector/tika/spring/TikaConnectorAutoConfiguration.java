/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.spring;

import io.github.kthoms.operaton.connector.tika.TikaConnectorPlugin;
import io.github.kthoms.operaton.connector.tika.connector.TikaDelegate;
import io.github.kthoms.operaton.connector.tika.document.TikaService;
import java.time.Duration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the Tika connector: the {@link TikaConnectorPlugin} (a process engine plugin, picked up by the Operaton
 * starter and closed with the context), the {@code tika} delegate bean and the {@link TikaService}. Switched off with
 * {@code operaton.extensions.connector.tika.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(TikaConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.tika", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(TikaConnectorProperties.class)
public class TikaConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    TikaConnectorPlugin tikaConnectorPlugin(TikaConnectorProperties properties) {
        TikaConnectorPlugin plugin = new TikaConnectorPlugin();
        plugin.setMaxDocumentBytes(properties.getMaxDocumentSize().toBytes());
        plugin.setMaxTextLength(properties.getMaxTextLength());
        plugin.setParseTimeoutMillis(parseTimeoutMillis(properties.getParseTimeout()));
        plugin.setMaxConcurrentParses(maxConcurrentParses(properties.getMaxConcurrentParses()));
        plugin.setMaxMetadataEntries(properties.getMaxMetadataEntries());
        plugin.setMaxMetadataValueLength(properties.getMaxMetadataValueLength());
        plugin.setMaxMetadataValues(properties.getMaxMetadataValues());
        plugin.setMaxUnpackedBytes(properties.getMaxUnpackedSize().toBytes());
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        // Spring resolves ${tika} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    /** The parse timeout in milliseconds: at least 1 ms; a Duration too large for a long saturates. */
    static long parseTimeoutMillis(Duration parseTimeout) {
        if (parseTimeout == null) {
            throw new IllegalArgumentException("parse-timeout must be set");
        }
        if (parseTimeout.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("parse-timeout must be at least 1 ms, got " + parseTimeout);
        }
        try {
            return parseTimeout.toMillis();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    static int maxConcurrentParses(int maxConcurrentParses) {
        if (maxConcurrentParses < 1 || maxConcurrentParses > TikaService.Settings.MAX_CONCURRENT_PARSES_LIMIT) {
            throw new IllegalArgumentException("max-concurrent-parses must be between 1 and "
                    + TikaService.Settings.MAX_CONCURRENT_PARSES_LIMIT + ", got " + maxConcurrentParses);
        }
        return maxConcurrentParses;
    }

    @Bean(name = TikaConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = TikaConnectorPlugin.DELEGATE_BEAN)
    TikaDelegate tika(TikaConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    // the plugin owns close(): Spring must not close the service before the engine and its job executor have stopped
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    TikaService tikaService(TikaConnectorPlugin plugin) {
        return plugin.getService();
    }
}
