/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-payout-create}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class PayoutCreateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PayoutCreateDelegate() {
        super(StripeAction.PAYOUT_CREATE, null);
    }

    public PayoutCreateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.PAYOUT_CREATE, registry);
    }
}
