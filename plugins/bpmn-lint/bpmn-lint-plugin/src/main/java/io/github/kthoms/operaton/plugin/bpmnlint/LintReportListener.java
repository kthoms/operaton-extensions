/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

/**
 * Receives the report of every deployment that has findings, before the deployment is accepted or rejected; use it
 * to feed metrics, a build log or an audit trail. Called inside the deployment command: keep it fast, and let
 * exceptions propagate (they fail the deployment).
 */
@FunctionalInterface
public interface LintReportListener {

    /** @param deploymentName name of the deployment, may be null */
    void onReport(String deploymentName, LintReport report);
}
