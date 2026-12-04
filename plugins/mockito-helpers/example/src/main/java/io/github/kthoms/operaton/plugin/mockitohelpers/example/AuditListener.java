/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.springframework.stereotype.Component;

/** Writes the approval of a loan to the audit log. */
@Component("auditListener")
public class AuditListener implements ExecutionListener {

    private final AuditLog auditLog;

    public AuditListener(AuditLog auditLog) {
        this.auditLog = auditLog;
    }

    @Override
    public void notify(DelegateExecution execution) {
        auditLog.record("loan of " + execution.getVariable("applicantId") + " approved: "
                + execution.getVariable("approvedAmount"));
    }
}
