/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-subscription-create}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class SubscriptionCreateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public SubscriptionCreateDelegate() {
        super(StripeAction.SUBSCRIPTION_CREATE, null);
    }

    public SubscriptionCreateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.SUBSCRIPTION_CREATE, registry);
    }
}
