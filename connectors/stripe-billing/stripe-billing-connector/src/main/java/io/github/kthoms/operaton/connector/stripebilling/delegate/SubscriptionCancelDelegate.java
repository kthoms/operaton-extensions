/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.delegate;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.internal.StripeAction;

/** Runs {@code stripe-billing-subscription-cancel}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class SubscriptionCancelDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public SubscriptionCancelDelegate() {
        super(StripeAction.SUBSCRIPTION_CANCEL, null);
    }

    public SubscriptionCancelDelegate(StripeAccountRegistry registry) {
        super(StripeAction.SUBSCRIPTION_CANCEL, registry);
    }
}
