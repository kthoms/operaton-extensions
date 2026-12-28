/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-transactions-read}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class TransactionsReadDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public TransactionsReadDelegate() {
        super(OpenBankingAction.TRANSACTIONS_READ, null);
    }

    public TransactionsReadDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.TRANSACTIONS_READ, registry);
    }
}
