/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.operaton.bpm.engine.delegate.CaseExecutionListener;
import org.operaton.bpm.engine.delegate.DelegateCaseExecution;
import org.operaton.bpm.engine.delegate.Expression;

/** An Operaton case execution listener (no Fluxnova 7 type) that records its string and expression field injections. */
public class PlainOperatonCaseListener implements CaseExecutionListener {

    private Expression fixed;
    private Expression computed;

    @Override
    public void notify(DelegateCaseExecution caseExecution) {
        Recorder.record("plain:" + fixed.getValue(caseExecution) + "/" + computed.getValue(caseExecution));
    }
}
