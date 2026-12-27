/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-payment-intent-cancel}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class PaymentIntentCancelDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PaymentIntentCancelDelegate() {
        super(StripeAction.PAYMENT_INTENT_CANCEL, null);
    }

    public PaymentIntentCancelDelegate(StripeAccountRegistry registry) {
        super(StripeAction.PAYMENT_INTENT_CANCEL, registry);
    }
}
