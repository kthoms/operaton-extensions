/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-subscription-cancel-at-period-end}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class SubscriptionCancelAtPeriodEndDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public SubscriptionCancelAtPeriodEndDelegate() {
        super(StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END, null);
    }

    public SubscriptionCancelAtPeriodEndDelegate(StripeAccountRegistry registry) {
        super(StripeAction.SUBSCRIPTION_CANCEL_AT_PERIOD_END, registry);
    }
}
