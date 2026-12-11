/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-refund-create}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class RefundCreateDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public RefundCreateDelegate() {
        super(StripeAction.REFUND_CREATE, null);
    }

    public RefundCreateDelegate(StripeAccountRegistry registry) {
        super(StripeAction.REFUND_CREATE, registry);
    }
}
