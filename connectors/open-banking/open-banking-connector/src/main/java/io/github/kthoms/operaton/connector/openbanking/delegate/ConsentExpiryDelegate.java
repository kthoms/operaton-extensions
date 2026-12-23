/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-consent-expiry}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class ConsentExpiryDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public ConsentExpiryDelegate() {
        super(OpenBankingAction.CONSENT_EXPIRY, null);
    }

    public ConsentExpiryDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.CONSENT_EXPIRY, registry);
    }
}
