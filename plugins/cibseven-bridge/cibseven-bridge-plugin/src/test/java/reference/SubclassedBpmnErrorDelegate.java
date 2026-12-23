/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.BpmnError;
import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.JavaDelegate;

/** Throws an extension's own subclass of the CIB seven {@code BpmnError}, with an error code and a message. */
public class SubclassedBpmnErrorDelegate implements JavaDelegate {

    /** The shape of an extension's domain error: a {@code BpmnError} that fixes its code. */
    public static class PolicyRejected extends BpmnError {
        public PolicyRejected(String message) {
            super("E1", message);
        }
    }

    @Override
    public void execute(DelegateExecution execution) {
        throw new PolicyRejected("rejected by policy");
    }
}
