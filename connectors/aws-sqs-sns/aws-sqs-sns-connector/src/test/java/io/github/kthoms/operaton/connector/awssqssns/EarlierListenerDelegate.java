/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Registers a {@code COMMITTED} listener that throws, before the connector registers its delivery: the engine stops
 * at the first listener that throws, so the listener of the connector never runs.
 */
public class EarlierListenerDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        Context.getCommandContext().getTransactionContext().addTransactionListener(TransactionState.COMMITTED, ctx -> {
            throw new IllegalStateException("earlier COMMITTED listener failed");
        });
    }
}
