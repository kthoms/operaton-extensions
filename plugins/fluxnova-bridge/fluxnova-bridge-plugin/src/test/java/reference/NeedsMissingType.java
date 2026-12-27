/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/** A Fluxnova 7 delegate whose supertype {@link MissingType} is absent at run time in the linking tests. */
public class NeedsMissingType implements JavaDelegate, MissingType {

    @Override
    public void execute(DelegateExecution execution) {
        throw new AssertionError("never linked");
    }
}
