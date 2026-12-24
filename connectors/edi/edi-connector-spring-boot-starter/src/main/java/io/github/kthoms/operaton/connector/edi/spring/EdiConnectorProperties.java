/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.spring;

import io.github.kthoms.operaton.connector.edi.EdiConnectorPlugin;
import io.github.kthoms.operaton.connector.edi.message.Settings;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Properties {@code operaton.extensions.connector.edi.*}; they only map onto the plugin's settings, which the
 * plugin validates (CFG-2).
 */
@ConfigurationProperties(prefix = EdiConnectorProperties.PREFIX)
public class EdiConnectorProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.connector.edi";

    /** Whether the auto-configuration is active. */
    private boolean enabled = true;

    /** The largest document accepted as input or produced as output. */
    private DataSize maxDocumentSize = DataSize.ofBytes(Settings.DEFAULT_MAX_DOCUMENT_BYTES);

    /** The largest number of segments read from or written to one document. */
    private int maxSegments = Settings.DEFAULT_MAX_SEGMENTS;

    /** The largest number of validation errors listed in a result; the error count is always complete. */
    private int maxErrors = Settings.DEFAULT_MAX_ERRORS;

    /** The largest number of data elements and components one segment of a read document may hold. */
    private int maxElementsPerSegment = Settings.DEFAULT_MAX_ELEMENTS_PER_SEGMENT;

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

    public int getMaxSegments() {
        return maxSegments;
    }

    public void setMaxSegments(int maxSegments) {
        this.maxSegments = maxSegments;
    }

    public int getMaxErrors() {
        return maxErrors;
    }

    public void setMaxErrors(int maxErrors) {
        this.maxErrors = maxErrors;
    }

    public int getMaxElementsPerSegment() {
        return maxElementsPerSegment;
    }

    public void setMaxElementsPerSegment(int maxElementsPerSegment) {
        this.maxElementsPerSegment = maxElementsPerSegment;
    }

    /**
     * Maps the properties onto a new plugin; the values are only copied, validation is the plugin's. The delegate bean
     * is declared by the auto-configuration, because Spring resolves {@code ${edi}} from the context.
     *
     * @return the plugin
     */
    public EdiConnectorPlugin toPlugin() {
        EdiConnectorPlugin plugin = new EdiConnectorPlugin();
        plugin.setMaxDocumentBytes(maxDocumentSize.toBytes());
        plugin.setMaxSegments(maxSegments);
        plugin.setMaxErrors(maxErrors);
        plugin.setMaxElementsPerSegment(maxElementsPerSegment);
        plugin.setRegisterDelegateBean(false);
        return plugin;
    }
}
