/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.delegate;

import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.internal.StripeAction;

/** Runs {@code stripe-invoice-retrieve}. Parameters and results: see {@link AbstractStripeDelegate} and the README. */
public class InvoiceRetrieveDelegate extends AbstractStripeDelegate {

    /** Finds the accounts through the engine that runs the task. */
    public InvoiceRetrieveDelegate() {
        super(StripeAction.INVOICE_RETRIEVE, null);
    }

    public InvoiceRetrieveDelegate(StripeAccountRegistry registry) {
        super(StripeAction.INVOICE_RETRIEVE, registry);
    }
}
