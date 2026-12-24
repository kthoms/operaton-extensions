/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-payment-intent-capture}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class PaymentIntentCaptureDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public PaymentIntentCaptureDelegate() {
        super(StripeAction.PAYMENT_INTENT_CAPTURE, null);
    }

    public PaymentIntentCaptureDelegate(StripeAccountRegistry registry) {
        super(StripeAction.PAYMENT_INTENT_CAPTURE, registry);
    }
}
