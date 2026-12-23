/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-balances-read}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class BalancesReadDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public BalancesReadDelegate() {
        super(OpenBankingAction.BALANCES_READ, null);
    }

    public BalancesReadDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.BALANCES_READ, registry);
    }
}
