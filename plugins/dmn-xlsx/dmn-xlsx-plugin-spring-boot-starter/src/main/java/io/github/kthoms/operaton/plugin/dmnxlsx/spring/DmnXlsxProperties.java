/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.spring;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.dmn-xlsx.*}; mapped one to one onto the plugin. */
@ConfigurationProperties(prefix = "operaton.extensions.plugin.dmn-xlsx")
public class DmnXlsxProperties {

    /** Whether the plugin is registered. */
    private boolean enabled = true;
    /** Resources whose name ends with this (ignoring case, must end with .xlsx) are converted to DMN. */
    private String resourceSuffix = ".dmn.xlsx";
    /** History time to live of generated decisions: ISO-8601 duration, number of days, or empty for none. */
    private String historyTimeToLive = "P180D";
    /** Default layout of workbooks: simple or advanced. */
    private String layout = "simple";
    /** Largest workbook in bytes that is converted; a bigger one fails the deployment. */
    private long maxWorkbookBytes = 10L * 1024 * 1024;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getResourceSuffix() {
        return resourceSuffix;
    }

    public void setResourceSuffix(String resourceSuffix) {
        this.resourceSuffix = resourceSuffix;
    }

    public String getHistoryTimeToLive() {
        return historyTimeToLive;
    }

    public void setHistoryTimeToLive(String historyTimeToLive) {
        this.historyTimeToLive = historyTimeToLive;
    }

    public long getMaxWorkbookBytes() {
        return maxWorkbookBytes;
    }

    public void setMaxWorkbookBytes(long maxWorkbookBytes) {
        this.maxWorkbookBytes = maxWorkbookBytes;
    }

    public String getLayout() {
        return layout;
    }

    public void setLayout(String layout) {
        this.layout = layout;
    }
}
