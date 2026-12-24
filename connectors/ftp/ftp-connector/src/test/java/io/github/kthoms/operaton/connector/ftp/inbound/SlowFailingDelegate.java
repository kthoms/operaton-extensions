/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp.inbound;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** An engine call that takes longer than the call-timeout of the poll and then fails. */
public class SlowFailingDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) throws InterruptedException {
        Thread.sleep(3_600);
        throw new IllegalStateException("More than one running instance matches");
    }
}
