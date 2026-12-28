/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.delegate;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;

/** Runs a parameterised query ({@code bigquery-query}). Parameters and results: see {@link AbstractBigqueryDelegate} and the README. */
public class BigqueryQueryDelegate extends AbstractBigqueryDelegate {

    /** Finds the connections through the engine that runs the task. */
    public BigqueryQueryDelegate() {
        super(BigqueryAction.QUERY, null);
    }

    public BigqueryQueryDelegate(BigqueryConnectionRegistry registry) {
        super(BigqueryAction.QUERY, registry);
    }
}
