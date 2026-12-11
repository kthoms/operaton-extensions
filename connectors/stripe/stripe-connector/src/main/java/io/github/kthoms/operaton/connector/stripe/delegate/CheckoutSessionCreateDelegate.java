/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-checkout-session-create}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class CheckoutSessionCreateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public CheckoutSessionCreateDelegate() {
        super(StripeAction.CHECKOUT_SESSION_CREATE, null);
    }

    public CheckoutSessionCreateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.CHECKOUT_SESSION_CREATE, registry);
    }
}
