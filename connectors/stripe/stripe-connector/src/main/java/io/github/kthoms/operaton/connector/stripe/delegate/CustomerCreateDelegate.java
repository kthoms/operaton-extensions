/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-customer-create}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class CustomerCreateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public CustomerCreateDelegate() {
        super(StripeAction.CUSTOMER_CREATE, null);
    }

    public CustomerCreateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.CUSTOMER_CREATE, registry);
    }
}
