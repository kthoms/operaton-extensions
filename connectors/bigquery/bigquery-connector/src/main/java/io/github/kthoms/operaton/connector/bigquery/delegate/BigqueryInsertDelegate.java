/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.delegate;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;

/** Streams rows into a table ({@code bigquery-insert}). Parameters and results: see {@link AbstractBigqueryDelegate} and the README. */
public class BigqueryInsertDelegate extends AbstractBigqueryDelegate {

    /** Finds the connections through the engine that runs the task. */
    public BigqueryInsertDelegate() {
        super(BigqueryAction.INSERT, null);
    }

    public BigqueryInsertDelegate(BigqueryConnectionRegistry registry) {
        super(BigqueryAction.INSERT, registry);
    }
}
