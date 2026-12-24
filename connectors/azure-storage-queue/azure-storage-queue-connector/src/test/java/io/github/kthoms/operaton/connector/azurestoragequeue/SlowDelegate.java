/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Takes its time, to make the messages behind it in a batch wait. */
public class SlowDelegate implements JavaDelegate {

    public static volatile long sleepMillis = 0;

    @Override
    public void execute(DelegateExecution execution) throws Exception {
        Thread.sleep(sleepMillis);
    }
}
