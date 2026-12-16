/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.spring;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.sla-deadlines.*}; mapped one to one onto the plugin. */
@ConfigurationProperties(prefix = SlaDeadlinesProperties.PREFIX)
public class SlaDeadlinesProperties {

    /** The property prefix. */
    public static final String PREFIX = "operaton.extensions.plugin.sla-deadlines";

    /** Quiet mode when false: no process SLA is scheduled and no breach is reported; the plugin stays registered. */
    private boolean enabled = true;

    /** Whether every breach is logged as a WARN line starting with sla.breach. */
    private boolean logBreaches = true;

    /** Whether breaches are counted in Micrometer, when a MeterRegistry bean exists. */
    private boolean metricsEnabled = true;

    /**
     * Default process SLA by process definition key, for example support-ticket=PT4H; used when the process declares
     * no sla.duration itself. The value is an ISO 8601 duration with an optional calendar selector (@support:PT4H).
     */
    private Map<String, String> defaultSla = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isLogBreaches() {
        return logBreaches;
    }

    public void setLogBreaches(boolean logBreaches) {
        this.logBreaches = logBreaches;
    }

    public boolean isMetricsEnabled() {
        return metricsEnabled;
    }

    public void setMetricsEnabled(boolean metricsEnabled) {
        this.metricsEnabled = metricsEnabled;
    }

    public Map<String, String> getDefaultSla() {
        return defaultSla;
    }

    public void setDefaultSla(Map<String, String> defaultSla) {
        this.defaultSla = defaultSla == null ? new LinkedHashMap<>() : new LinkedHashMap<>(defaultSla);
    }
}
