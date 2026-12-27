/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.DelegateExecution;

/** A bean called from a method expression with a CIB seven-typed parameter. */
public class Guard {

    public boolean check(DelegateExecution execution) {
        execution.setVariable("guardSaw", execution.getClass().getName());
        return true;
    }
}
