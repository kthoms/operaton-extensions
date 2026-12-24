/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.camunda.bpm.engine.delegate.DelegateExecution;

/** A method with a Camunda 7 parameter and a primitive one: {@code check(DelegateExecution, int)}. */
public class CountGuard {

    public boolean check(DelegateExecution execution, int count) {
        Recorder.record("int:" + count + ":" + execution.getCurrentActivityId());
        return true;
    }
}
