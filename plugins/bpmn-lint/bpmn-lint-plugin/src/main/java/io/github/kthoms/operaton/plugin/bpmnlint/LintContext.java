/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.operaton.bpm.model.xml.instance.ModelElementInstance;

/** What a rule sees while it checks one resource, and where it reports to. One instance per rule and resource. */
public final class LintContext {

    private final String ruleId;
    private final Severity severity;
    private final String resource;
    private final Set<String> processKeysInRun;
    private final Predicate<String> processKnownElsewhere;
    private final List<Finding> sink;

    LintContext(
            String ruleId,
            Severity severity,
            String resource,
            Set<String> processKeysInRun,
            Predicate<String> processKnownElsewhere,
            List<Finding> sink) {
        this.ruleId = ruleId;
        this.severity = severity;
        this.resource = resource;
        this.processKeysInRun = processKeysInRun;
        this.processKnownElsewhere = processKnownElsewhere;
        this.sink = sink;
    }

    /** Name of the resource being checked. */
    public String resource() {
        return resource;
    }

    /**
     * Whether a process with this key (BPMN process id) exists: in any resource of the same lint run (a deployment),
     * or, in the engine plugin, already deployed.
     */
    public boolean isProcessKnown(String processKey) {
        return processKeysInRun.contains(processKey) || processKnownElsewhere.test(processKey);
    }

    /**
     * Reports a violation at an element; the element id is its own or that of its nearest ancestor with one. A
     * violation inside a process that is not executable is dropped: the engine does not deploy such a process
     * ({@code isExecutable="true"} is required, see {@link #isExecutable}), so there is nothing to reject.
     */
    public void report(ModelElementInstance element, String message) {
        if (isInNonExecutableProcess(element)) {
            return;
        }
        report(idOf(element), message);
    }

    /** Reports a violation at an element id. */
    public void report(String elementId, String message) {
        sink.add(new Finding(ruleId, severity, resource, elementId == null ? "" : elementId, message));
    }

    /** As the engine for a new deployment: only {@code isExecutable="true"} makes a process deployable. */
    static boolean isExecutable(org.operaton.bpm.model.bpmn.instance.Process process) {
        return Boolean.parseBoolean(process.getAttributeValue("isExecutable"));
    }

    private static boolean isInNonExecutableProcess(ModelElementInstance element) {
        for (ModelElementInstance current = element; current != null; current = current.getParentElement()) {
            if (current instanceof org.operaton.bpm.model.bpmn.instance.Process process) {
                return !isExecutable(process);
            }
        }
        return false;
    }

    static String idOf(ModelElementInstance element) {
        for (ModelElementInstance current = element; current != null; current = current.getParentElement()) {
            String id = current.getAttributeValue("id");
            if (id != null && !id.isBlank()) {
                return id;
            }
        }
        return "";
    }
}
