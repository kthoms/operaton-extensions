/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-payout-retrieve}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class PayoutRetrieveDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PayoutRetrieveDelegate() {
        super(StripeAction.PAYOUT_RETRIEVE, null);
    }

    public PayoutRetrieveDelegate(StripeAccountRegistry registry) {
        super(StripeAction.PAYOUT_RETRIEVE, registry);
    }
}
