/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.spring;

import io.github.kthoms.operaton.connector.einvoice.EInvoiceConnectorPlugin;
import io.github.kthoms.operaton.connector.einvoice.invoice.Settings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Properties {@code operaton.extensions.connector.e-invoice.*}; they only map onto the plugin's settings, which the
 * plugin validates (CFG-2).
 */
@ConfigurationProperties(prefix = EInvoiceConnectorProperties.PREFIX)
public class EInvoiceConnectorProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.e-invoice";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The largest PDF or XML accepted as input or produced as output. */
    private DataSize maxDocumentSize = DataSize.ofBytes(Settings.DEFAULT_MAX_DOCUMENT_BYTES);

    /** The deepest element nesting accepted when parsing an invoice, between 4 and 1000. */
    private int maxXmlDepth = Settings.DEFAULT_MAX_XML_DEPTH;

    /** The largest number of elements accepted when parsing an invoice. */
    private int maxXmlElements = Settings.DEFAULT_MAX_XML_ELEMENTS;

    /** The largest number of invoice lines read from a document or written to one. */
    private int maxLines = Settings.DEFAULT_MAX_LINES;

    /**
     * The longest a parse of an untrusted document may take, waiting for a free parse slot included; a longer one
     * fails the call and cancels the parse.
     */
    private Duration parseTimeout = Duration.ofMillis(Settings.DEFAULT_PARSE_TIMEOUT_MILLIS);

    /** The largest number of parses that run at the same time, 1 to 1000. */
    private int maxConcurrentParses = Settings.DEFAULT_MAX_CONCURRENT_PARSES;

    public Duration getParseTimeout() {
        return parseTimeout;
    }

    public void setParseTimeout(Duration parseTimeout) {
        this.parseTimeout = parseTimeout;
    }

    public int getMaxConcurrentParses() {
        return maxConcurrentParses;
    }

    public void setMaxConcurrentParses(int maxConcurrentParses) {
        this.maxConcurrentParses = maxConcurrentParses;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DataSize getMaxDocumentSize() {
        return maxDocumentSize;
    }

    public void setMaxDocumentSize(DataSize maxDocumentSize) {
        this.maxDocumentSize = maxDocumentSize;
    }

    public int getMaxXmlDepth() {
        return maxXmlDepth;
    }

    public void setMaxXmlDepth(int maxXmlDepth) {
        this.maxXmlDepth = maxXmlDepth;
    }

    public int getMaxXmlElements() {
        return maxXmlElements;
    }

    public void setMaxXmlElements(int maxXmlElements) {
        this.maxXmlElements = maxXmlElements;
    }

    public int getMaxLines() {
        return maxLines;
    }

    public void setMaxLines(int maxLines) {
        this.maxLines = maxLines;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the plugin's. The delegate bean
     * is declared by the auto-configuration, because Spring resolves {@code ${einvoice}} from the context.
     *
     * @return the plugin
     */
    public EInvoiceConnectorPlugin toPlugin() {
        long timeoutMillis = parseTimeoutMillis();
        if (maxConcurrentParses < 1 || maxConcurrentParses > Settings.MAX_CONCURRENT_PARSES_LIMIT) {
            throw new IllegalArgumentException("max-concurrent-parses must be between 1 and "
                    + Settings.MAX_CONCURRENT_PARSES_LIMIT + ", got " + maxConcurrentParses);
        }
        EInvoiceConnectorPlugin plugin = new EInvoiceConnectorPlugin();
        plugin.setMaxDocumentBytes(maxDocumentSize.toBytes());
        plugin.setMaxXmlDepth(maxXmlDepth);
        plugin.setMaxXmlElements(maxXmlElements);
        plugin.setMaxLines(maxLines);
        plugin.setParseTimeoutMillis(timeoutMillis);
        plugin.setMaxConcurrentParses(maxConcurrentParses);
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }

    /** The parse timeout in milliseconds; a duration beyond what a {@code long} of milliseconds holds saturates. */
    private long parseTimeoutMillis() {
        if (parseTimeout == null) {
            throw new IllegalArgumentException("parse-timeout must be set");
        }
        // the sign first: only a huge positive duration saturates, a huge negative one is below the minimum
        if (parseTimeout.isNegative() || parseTimeout.isZero() || parseTimeout.compareTo(Duration.ofMillis(1)) < 0) {
            throw new IllegalArgumentException("parse-timeout must be at least 1 ms, got " + parseTimeout);
        }
        try {
            return parseTimeout.toMillis();
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }
}
