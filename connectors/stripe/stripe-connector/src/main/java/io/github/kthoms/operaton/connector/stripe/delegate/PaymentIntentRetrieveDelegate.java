/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-payment-intent-retrieve}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class PaymentIntentRetrieveDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PaymentIntentRetrieveDelegate() {
        super(StripeAction.PAYMENT_INTENT_RETRIEVE, null);
    }

    public PaymentIntentRetrieveDelegate(StripeAccountRegistry registry) {
        super(StripeAction.PAYMENT_INTENT_RETRIEVE, registry);
    }
}
