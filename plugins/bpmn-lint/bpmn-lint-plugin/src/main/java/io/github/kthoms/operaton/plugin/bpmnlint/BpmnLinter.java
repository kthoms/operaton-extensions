/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import io.github.kthoms.operaton.plugin.bpmnlint.rules.BuiltInRules;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Predicate;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.operaton.bpm.model.bpmn.instance.Process;

/**
 * Runs lint rules over BPMN models, with or without an engine: the only runtime dependency is the Operaton BPMN
 * model API. Immutable and thread-safe.
 *
 * <pre>{@code
 * LintReport report = BpmnLinter.withDefaults().lint("order.bpmn", Files.newInputStream(path));
 * if (report.hasErrors()) {
 *     throw new AssertionError(report.format());
 * }
 * }</pre>
 */
public final class BpmnLinter {

    private final List<LintRule> rules;
    private final Map<String, Severity> overrides;

    private BpmnLinter(List<LintRule> rules, Map<String, Severity> overrides) {
        this.rules = List.copyOf(rules);
        this.overrides = Map.copyOf(overrides);
    }

    /** A linter with the built-in rules at their default severities. */
    public static BpmnLinter withDefaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** All registered rules, including disabled ones, in registration order. */
    public List<LintRule> rules() {
        return rules;
    }

    /** The configured severity of a rule: the override, or the rule's default. */
    public Severity severityOf(LintRule rule) {
        return overrides.getOrDefault(rule.id(), rule.defaultSeverity());
    }

    /**
     * Lints one model; calls to processes outside it are unresolvable. As the engine, only processes with
     * {@code isExecutable="true"} count: findings inside other processes are dropped and they are not call targets.
     */
    public LintReport lint(String resource, BpmnModelInstance model) {
        return lint(Map.of(resource, model));
    }

    /**
     * Parses and lints one BPMN document.
     *
     * @throws org.operaton.bpm.model.xml.ModelParseException when the document is not valid BPMN XML
     */
    public LintReport lint(String resource, InputStream bpmnXml) {
        return lint(resource, Bpmn.readModelFromStream(bpmnXml));
    }

    /** Lints a set of models that are deployed together (resource name to model); processes may call each other. */
    public LintReport lint(Map<String, BpmnModelInstance> models) {
        return lint(models, key -> false);
    }

    /**
     * As {@link #lint(Map)}, with a predicate that tells whether a process key is known outside the models (for
     * example already deployed in an engine).
     */
    public LintReport lint(Map<String, BpmnModelInstance> models, Predicate<String> processKnownElsewhere) {
        if (models == null || processKnownElsewhere == null) {
            throw new IllegalArgumentException("models and processKnownElsewhere must not be null");
        }
        Set<String> keys = new LinkedHashSet<>();
        for (BpmnModelInstance model : models.values()) {
            for (Process process : model.getModelElementsByType(Process.class)) {
                if (process.getId() != null && LintContext.isExecutable(process)) {
                    keys.add(process.getId());
                }
            }
        }
        List<Finding> findings = new ArrayList<>();
        for (Map.Entry<String, BpmnModelInstance> entry : models.entrySet()) {
            for (LintRule rule : rules) {
                Severity severity = severityOf(rule);
                if (severity == Severity.OFF) {
                    continue;
                }
                rule.check(
                        entry.getValue(),
                        new LintContext(rule.id(), severity, entry.getKey(), keys, processKnownElsewhere, findings));
            }
        }
        return new LintReport(findings);
    }

    /** Collects the rules and severity overrides; {@link #build()} validates them. */
    public static final class Builder {

        private boolean builtIn = true;
        private final List<LintRule> extra = new ArrayList<>();
        private final Map<String, Severity> overrides = new LinkedHashMap<>();

        private Builder() {}

        /** Whether the built-in rules are registered; default true. */
        public Builder builtInRules(boolean enabled) {
            this.builtIn = enabled;
            return this;
        }

        /** Registers a rule. Its id must be unique among all rules. */
        public Builder rule(LintRule rule) {
            if (rule == null) {
                throw new IllegalArgumentException("rule must not be null");
            }
            extra.add(rule);
            return this;
        }

        /** Registers a rule per implementation of {@link LintRule} found as a Java service in the class loader. */
        public Builder loadServiceRules(ClassLoader classLoader) {
            for (LintRule rule : ServiceLoader.load(LintRule.class, classLoader)) {
                extra.add(rule);
            }
            return this;
        }

        /** Overrides the severity of a rule; {@link Severity#OFF} disables it. The id must be registered. */
        public Builder severity(String ruleId, Severity severity) {
            if (ruleId == null || severity == null) {
                throw new IllegalArgumentException("ruleId and severity must not be null");
            }
            overrides.put(ruleId, severity);
            return this;
        }

        public Builder severities(Map<String, Severity> severities) {
            severities.forEach(this::severity);
            return this;
        }

        /**
         * @throws IllegalArgumentException for a blank or duplicate rule id, or a severity for an unknown rule
         */
        public BpmnLinter build() {
            List<LintRule> all = new ArrayList<>();
            if (builtIn) {
                all.addAll(BuiltInRules.all());
            }
            all.addAll(extra);
            Set<String> ids = new LinkedHashSet<>();
            for (LintRule rule : all) {
                if (rule.id() == null || rule.id().isBlank()) {
                    throw new IllegalArgumentException(
                            "lint rule " + rule.getClass().getName() + " has a blank id");
                }
                if (rule.defaultSeverity() == null) {
                    throw new IllegalArgumentException("lint rule '" + rule.id() + "' has no default severity");
                }
                if (!ids.add(rule.id())) {
                    throw new IllegalArgumentException("duplicate lint rule id '" + rule.id() + "'");
                }
            }
            for (String id : overrides.keySet()) {
                if (!ids.contains(id)) {
                    throw new IllegalArgumentException(
                            "severity configured for unknown lint rule '" + id + "', known rules: " + ids);
                }
            }
            return new BpmnLinter(all, overrides);
        }
    }
}
