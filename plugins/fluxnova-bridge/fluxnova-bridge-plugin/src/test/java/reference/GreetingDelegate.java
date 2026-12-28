/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.Expression;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/** Sets {@code greeting} to the injected prefix (default {@code Hello}) and the {@code name} variable. */
public class GreetingDelegate implements JavaDelegate {

    private Expression greetingPrefix;

    @Override
    public void execute(DelegateExecution execution) {
        String prefix = greetingPrefix == null ? "Hello" : (String) greetingPrefix.getValue(execution);
        execution.setVariable("greeting", prefix + " " + execution.getVariable("name"));
    }
}
