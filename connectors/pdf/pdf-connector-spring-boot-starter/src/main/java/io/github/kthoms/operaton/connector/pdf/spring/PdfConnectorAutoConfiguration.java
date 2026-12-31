/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.spring;

import io.github.kthoms.operaton.connector.pdf.PdfConnectorPlugin;
import io.github.kthoms.operaton.connector.pdf.connector.PdfDelegate;
import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import java.time.Duration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Configures the PDF connector: the {@link PdfConnectorPlugin} (a process engine plugin, picked up by the Operaton
 * starter and closed with the context), the {@code pdf} delegate bean and the {@link PdfService}. Switched off with
 * {@code operaton.extensions.connector.pdf.enabled=false}.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(PdfConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.pdf", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(PdfConnectorProperties.class)
public class PdfConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    PdfConnectorPlugin pdfConnectorPlugin(PdfConnectorProperties properties) {
        PdfConnectorPlugin plugin = new PdfConnectorPlugin();
        plugin.setTemplates(properties.getTemplates());
        plugin.setPageSize(properties.getPageSize());
        plugin.setMarginMillimetres(properties.getMargin());
        plugin.setPageNumbers(properties.isPageNumbers());
        plugin.setMaxDocumentBytes(properties.getMaxDocumentSize().toBytes());
        plugin.setMaxPages(properties.getMaxPages());
        plugin.setMaxMergeDocuments(properties.getMaxMergeDocuments());
        plugin.setMaxMergeBytes(properties.getMaxMergeSize().toBytes());
        plugin.setMaxTextLength(properties.getMaxTextLength());
        plugin.setMaxHtmlLength(properties.getMaxHtmlLength());
        plugin.setParseTimeoutMillis(parseTimeoutMillis(properties.getParseTimeout()));
        plugin.setMaxConcurrentParses(maxConcurrentParses(properties.getMaxConcurrentParses()));
        plugin.setStringVariableLimit(properties.getStringVariableLimit());
        PdfConnectorProperties.Fonts fonts = properties.getFonts();
        plugin.setFontRegular(fonts.getRegular());
        plugin.setFontBold(fonts.getBold());
        plugin.setFontItalic(fonts.getItalic());
        plugin.setFontBoldItalic(fonts.getBoldItalic());
        plugin.setFontMono(fonts.getMono());
        // Spring resolves ${pdf} from the context
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    /** The parse timeout in milliseconds; fails naming the property, saturates at {@code Long.MAX_VALUE}. */
    static long parseTimeoutMillis(Duration timeout) {
        if (timeout == null) {
            throw new IllegalArgumentException("parse-timeout must be set");
        }
        // the sign first: a hugely negative Duration must not saturate to "no timeout"
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("parse-timeout must be at least 1 ms, got " + timeout);
        }
        long millis;
        try {
            millis = timeout.toMillis();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
        if (millis < 1) {
            throw new IllegalArgumentException("parse-timeout must be at least 1 ms, got " + timeout);
        }
        return millis;
    }

    static int maxConcurrentParses(int maxConcurrentParses) {
        if (maxConcurrentParses < 1 || maxConcurrentParses > PdfService.Settings.MAX_CONCURRENT_PARSES_LIMIT) {
            throw new IllegalArgumentException("max-concurrent-parses must be between 1 and "
                    + PdfService.Settings.MAX_CONCURRENT_PARSES_LIMIT + ", got " + maxConcurrentParses);
        }
        return maxConcurrentParses;
    }

    @Bean(name = PdfConnectorPlugin.DELEGATE_BEAN)
    @ConditionalOnMissingBean(name = PdfConnectorPlugin.DELEGATE_BEAN)
    PdfDelegate pdf(PdfConnectorPlugin plugin) {
        return plugin.getDelegate();
    }

    // destroyMethod "": the plugin owns close() and runs it after the engine stopped; Spring must not infer it
    @Bean(destroyMethod = "")
    @ConditionalOnMissingBean
    PdfService pdfService(PdfConnectorPlugin plugin) {
        return plugin.getService();
    }
}
