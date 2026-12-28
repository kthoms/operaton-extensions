/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.delegate;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingRegistry;
import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;

/** Runs {@code open-banking-consent-status}. Parameters and results: see {@link AbstractOpenBankingDelegate} and the README. */
public class ConsentStatusDelegate extends AbstractOpenBankingDelegate {

    /** Finds the connections through the engine that runs the task. */
    public ConsentStatusDelegate() {
        super(OpenBankingAction.CONSENT_STATUS, null);
    }

    public ConsentStatusDelegate(OpenBankingRegistry registry) {
        super(OpenBankingAction.CONSENT_STATUS, registry);
    }
}
