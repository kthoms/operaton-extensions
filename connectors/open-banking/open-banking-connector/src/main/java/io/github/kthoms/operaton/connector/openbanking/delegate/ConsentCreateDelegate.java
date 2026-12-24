/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-consent-create}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class ConsentCreateDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public ConsentCreateDelegate() {
        super(OpenBankingAction.CONSENT_CREATE, null);
    }

    public ConsentCreateDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.CONSENT_CREATE, registry);
    }
}
