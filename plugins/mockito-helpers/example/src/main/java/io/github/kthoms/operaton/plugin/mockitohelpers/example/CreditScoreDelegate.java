/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Looks the applicant up at the credit bureau; an applicant without a record is a business error. */
@Component("creditScoreDelegate")
public class CreditScoreDelegate implements JavaDelegate {

    public static final String CREDIT_RECORD_MISSING = "CREDIT_RECORD_MISSING";

    private final CreditBureau bureau;

    public CreditScoreDelegate(CreditBureau bureau) {
        this.bureau = bureau;
    }

    @Override
    public void execute(DelegateExecution execution) {
        String applicantId = (String) execution.getVariable("applicantId");
        int score = bureau.scoreOf(applicantId)
                .orElseThrow(() -> new BpmnError(CREDIT_RECORD_MISSING, "no credit record for " + applicantId));
        execution.setVariable("creditScore", score);
    }
}
