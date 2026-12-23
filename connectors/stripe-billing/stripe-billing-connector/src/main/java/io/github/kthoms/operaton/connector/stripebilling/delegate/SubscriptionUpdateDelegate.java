/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-subscription-update}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class SubscriptionUpdateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public SubscriptionUpdateDelegate() {
        super(StripeAction.SUBSCRIPTION_UPDATE, null);
    }

    public SubscriptionUpdateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.SUBSCRIPTION_UPDATE, registry);
    }
}
