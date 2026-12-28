/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;

/** {@code check(DelegateExecution, int)} and its {@code Integer} overload on one bean. */
public class OverloadedCountGuard {

    public boolean check(DelegateExecution execution, int count) {
        Recorder.record("int:" + count + ":" + execution.getCurrentActivityId());
        return true;
    }

    public boolean check(DelegateExecution execution, Integer count) {
        Recorder.record("Integer:" + count + ":" + execution.getCurrentActivityId());
        return true;
    }
}
