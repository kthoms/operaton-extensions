/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-consent-renew}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class ConsentRenewDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public ConsentRenewDelegate() {
        super(OpenBankingAction.CONSENT_RENEW, null);
    }

    public ConsentRenewDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.CONSENT_RENEW, registry);
    }
}
