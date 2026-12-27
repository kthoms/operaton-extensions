/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.util.concurrent.atomic.AtomicInteger;
import org.finos.fluxnova.bpm.engine.OptimisticLockingException;
import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;

/** Throws the Fluxnova 7 {@code OptimisticLockingException} on its first run, then sets {@code done}. */
public class OptimisticLockingDelegate implements JavaDelegate {

    public static final AtomicInteger RUNS = new AtomicInteger();

    @Override
    public void execute(DelegateExecution execution) {
        if (RUNS.incrementAndGet() == 1) {
            throw new OptimisticLockingException("concurrent update of the order");
        }
        execution.setVariable("done", true);
    }
}
