/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-customer-retrieve}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class CustomerRetrieveDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public CustomerRetrieveDelegate() {
        super(StripeAction.CUSTOMER_RETRIEVE, null);
    }

    public CustomerRetrieveDelegate(StripeAccountRegistry registry) {
        super(StripeAction.CUSTOMER_RETRIEVE, registry);
    }
}
