/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import org.operaton.bpm.engine.ProcessEngineException;

/** Thrown from the deployment when the lint report demands rejection; the whole deployment is rolled back. */
public class BpmnLintException extends ProcessEngineException {

    private static final long serialVersionUID = 1L;

    private final transient LintReport report;

    public BpmnLintException(String deploymentName, LintReport report) {
        super("BPMN lint rejected deployment" + (deploymentName == null ? "" : " '" + deploymentName + "'") + ": "
                + report.errors().size() + " error(s), " + report.warnings().size() + " warning(s)"
                + System.lineSeparator() + report.format());
        this.report = report;
    }

    /** The complete report, errors and warnings; null after the exception was serialized and read back. */
    public LintReport getReport() {
        return report;
    }
}
