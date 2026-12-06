/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.persistence.deploy.Deployer;

/**
 * Process engine plugin that lints the BPMN resources of every new deployment and rejects the deployment (nothing is
 * deployed) when the report has errors. Findings with severity WARNING are logged and passed to the
 * {@link LintReportListener}. The plugin registers a {@link BpmnLintDeployer} ahead of the engine's own deployers
 * through {@code customPreDeployers}.
 *
 * <p>Rules: the built-in ones (see {@link io.github.kthoms.operaton.plugin.bpmnlint.rules.BuiltInRules}), rules
 * found as Java services ({@link LintRule}) unless {@link #setLoadServiceRules(boolean)} is false, and rules added
 * with {@link #addRule(LintRule)}. Misconfiguration (unknown rule id, bad severity) fails the engine start. All
 * settings are read in {@code preInit}; calling a setter or {@link #addRule} afterwards has no effect.
 */
public class BpmnLintPlugin extends AbstractProcessEnginePlugin {

    private String severities = "";
    private boolean failOnError = true;
    private boolean failOnWarning = false;
    private boolean loadServiceRules = true;
    private LintReportListener reportListener;
    private final List<LintRule> rules = new CopyOnWriteArrayList<>();

    /**
     * Severity overrides as {@code rule-id=ERROR|WARNING|OFF}, comma separated, for example
     * {@code history-time-to-live=ERROR,element-name=OFF}.
     */
    public String getSeverities() {
        return severities;
    }

    public void setSeverities(String severities) {
        this.severities = severities;
    }

    /** Reject a deployment that has findings with severity ERROR (default true); false only logs them. */
    public boolean isFailOnError() {
        return failOnError;
    }

    public void setFailOnError(boolean failOnError) {
        this.failOnError = failOnError;
    }

    /** Reject a deployment that has findings with severity WARNING (default false). */
    public boolean isFailOnWarning() {
        return failOnWarning;
    }

    public void setFailOnWarning(boolean failOnWarning) {
        this.failOnWarning = failOnWarning;
    }

    /** Whether rules registered as Java services are loaded (default true). */
    public boolean isLoadServiceRules() {
        return loadServiceRules;
    }

    public void setLoadServiceRules(boolean loadServiceRules) {
        this.loadServiceRules = loadServiceRules;
    }

    /** Code only: receives the report of every deployment with findings. */
    public LintReportListener getReportListener() {
        return reportListener;
    }

    public void setReportListener(LintReportListener reportListener) {
        this.reportListener = reportListener;
    }

    /** Registers a rule in addition to the built-in ones. */
    public BpmnLintPlugin addRule(LintRule rule) {
        if (rule == null) {
            throw new IllegalArgumentException("rule must not be null");
        }
        rules.add(rule);
        return this;
    }

    /** Parses {@code severities}; fails on a malformed entry. */
    static Map<String, Severity> parseSeverities(String text) {
        Map<String, Severity> result = new LinkedHashMap<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        for (String entry : text.split(",")) {
            if (entry.isBlank()) {
                continue;
            }
            int eq = entry.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("bpmn-lint: severities entry '" + entry.trim()
                        + "' is not of the form rule-id=ERROR|WARNING|OFF");
            }
            result.put(entry.substring(0, eq).trim(), Severity.parse(entry.substring(eq + 1)));
        }
        return result;
    }

    /** The linter this plugin's settings describe. */
    BpmnLinter buildLinter() {
        BpmnLinter.Builder builder = BpmnLinter.builder();
        if (loadServiceRules) {
            builder.loadServiceRules(getClass().getClassLoader());
        }
        rules.forEach(builder::rule);
        builder.severities(parseSeverities(severities));
        return builder.build();
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        BpmnLintDeployer deployer = new BpmnLintDeployer(buildLinter(), failOnError, failOnWarning, reportListener);
        List<Deployer> deployers = new ArrayList<>();
        if (configuration.getCustomPreDeployers() != null) {
            deployers.addAll(configuration.getCustomPreDeployers());
        }
        deployers.add(deployer);
        configuration.setCustomPreDeployers(deployers);
    }
}
