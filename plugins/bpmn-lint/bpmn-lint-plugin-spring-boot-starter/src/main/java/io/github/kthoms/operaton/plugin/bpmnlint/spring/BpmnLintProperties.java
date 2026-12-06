/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.spring;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.bpmn-lint.*}; mapped one to one onto the plugin. */
@ConfigurationProperties(prefix = "operaton.extensions.plugin.bpmn-lint")
public class BpmnLintProperties {

    /** Whether the plugin is registered. */
    private boolean enabled = true;
    /** Severity per rule id: error, warning or off. Unknown rule ids fail the start. */
    private Map<String, String> severities = new LinkedHashMap<>();
    /** Reject a deployment that has findings with severity error; false only logs them. */
    private boolean failOnError = true;
    /** Reject a deployment that has findings with severity warning. */
    private boolean failOnWarning = false;
    /** Whether rules registered as Java services (META-INF/services) are loaded. */
    private boolean loadServiceRules = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Map<String, String> getSeverities() {
        return severities;
    }

    public void setSeverities(Map<String, String> severities) {
        this.severities = severities;
    }

    public boolean isFailOnError() {
        return failOnError;
    }

    public void setFailOnError(boolean failOnError) {
        this.failOnError = failOnError;
    }

    public boolean isFailOnWarning() {
        return failOnWarning;
    }

    public void setFailOnWarning(boolean failOnWarning) {
        this.failOnWarning = failOnWarning;
    }

    public boolean isLoadServiceRules() {
        return loadServiceRules;
    }

    public void setLoadServiceRules(boolean loadServiceRules) {
        this.loadServiceRules = loadServiceRules;
    }
}
