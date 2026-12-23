/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.spring;

import io.github.kthoms.operaton.connector.iso20022.Iso20022ConnectorPlugin;
import io.github.kthoms.operaton.connector.iso20022.message.Settings;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Properties {@code operaton.extensions.connector.iso20022.*}; they only map onto the plugin's settings, which the
 * plugin validates (CFG-2).
 */
@ConfigurationProperties(prefix = Iso20022ConnectorProperties.PREFIX)
public class Iso20022ConnectorProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.iso20022";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The largest message accepted as input or produced as output. */
    private DataSize maxDocumentSize = DataSize.ofBytes(Settings.DEFAULT_MAX_DOCUMENT_BYTES);

    /** The deepest element nesting accepted when parsing a statement, between 4 and 1000. */
    private int maxXmlDepth = Settings.DEFAULT_MAX_XML_DEPTH;

    /** The largest number of elements accepted when parsing a statement. */
    private int maxXmlElements = Settings.DEFAULT_MAX_XML_ELEMENTS;

    /** The largest number of entries (transactions) read from a statement or notification. */
    private int maxEntries = Settings.DEFAULT_MAX_ENTRIES;

    /** The largest number of payments or collections written to one message. */
    private int maxPayments = Settings.DEFAULT_MAX_PAYMENTS;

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

    public int getMaxEntries() {
        return maxEntries;
    }

    public void setMaxEntries(int maxEntries) {
        this.maxEntries = maxEntries;
    }

    public int getMaxPayments() {
        return maxPayments;
    }

    public void setMaxPayments(int maxPayments) {
        this.maxPayments = maxPayments;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the plugin's. The delegate bean
     * is declared by the auto-configuration, because Spring resolves {@code ${iso20022}} from the context.
     *
     * @return the plugin
     */
    public Iso20022ConnectorPlugin toPlugin() {
        Iso20022ConnectorPlugin plugin = new Iso20022ConnectorPlugin();
        plugin.setMaxDocumentBytes(maxDocumentSize.toBytes());
        plugin.setMaxXmlDepth(maxXmlDepth);
        plugin.setMaxXmlElements(maxXmlElements);
        plugin.setMaxEntries(maxEntries);
        plugin.setMaxPayments(maxPayments);
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }
}
