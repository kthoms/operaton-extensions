/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-institutions-list}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class InstitutionsListDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public InstitutionsListDelegate() {
        super(OpenBankingAction.INSTITUTIONS_LIST, null);
    }

    public InstitutionsListDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.INSTITUTIONS_LIST, registry);
    }
}
