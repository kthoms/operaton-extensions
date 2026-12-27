/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.Expression;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** An Operaton delegate (no Fluxnova 7 type) that records its string and expression field injections. */
public class PlainOperatonDelegate implements JavaDelegate {

    private Expression fixed;
    private Expression computed;

    @Override
    public void execute(DelegateExecution execution) {
        execution.setVariable("plain", fixed.getValue(execution) + "/" + computed.getValue(execution));
    }
}
