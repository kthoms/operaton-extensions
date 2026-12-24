/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.delegate;

import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.internal.PaymentsAction;

/** Runs {@code payments-create}. Parameters and results: see {@link AbstractPaymentsDelegate} and the README. */
public class CreateDelegate extends AbstractPaymentsDelegate {

    /** Finds the connections through the engine that runs the task. */
    public CreateDelegate() {
        super(PaymentsAction.CREATE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public CreateDelegate(PaymentsRegistry registry) {
        super(PaymentsAction.CREATE, registry);
    }
}
