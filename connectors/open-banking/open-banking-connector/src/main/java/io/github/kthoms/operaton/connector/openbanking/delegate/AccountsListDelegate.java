/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-accounts-list}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class AccountsListDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public AccountsListDelegate() {
        super(OpenBankingAction.ACCOUNTS_LIST, null);
    }

    public AccountsListDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.ACCOUNTS_LIST, registry);
    }
}
