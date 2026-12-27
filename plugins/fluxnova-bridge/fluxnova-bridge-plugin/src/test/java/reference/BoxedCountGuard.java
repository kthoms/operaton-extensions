/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;

/** A method with a Fluxnova 7 parameter and a boxed one: {@code check(DelegateExecution, Integer)}. */
public class BoxedCountGuard {

    public boolean check(DelegateExecution execution, Integer count) {
        Recorder.record("Integer:" + count + ":" + execution.getCurrentActivityId());
        return true;
    }
}
