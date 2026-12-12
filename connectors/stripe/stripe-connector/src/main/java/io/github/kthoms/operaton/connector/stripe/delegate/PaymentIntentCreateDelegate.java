/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-payment-intent-create}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class PaymentIntentCreateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PaymentIntentCreateDelegate() {
        super(StripeAction.PAYMENT_INTENT_CREATE, null);
    }

    public PaymentIntentCreateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.PAYMENT_INTENT_CREATE, registry);
    }
}
