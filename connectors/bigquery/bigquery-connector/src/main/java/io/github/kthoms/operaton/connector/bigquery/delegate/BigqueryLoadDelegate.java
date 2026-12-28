/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.delegate;

import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionRegistry;
import io.github.kthoms.operaton.connector.bigquery.internal.BigqueryAction;

/** Loads files from Cloud Storage into a table ({@code bigquery-load}). Parameters and results: see {@link AbstractBigqueryDelegate} and the README. */
public class BigqueryLoadDelegate extends AbstractBigqueryDelegate {

    /** Finds the connections through the engine that runs the task. */
    public BigqueryLoadDelegate() {
        super(BigqueryAction.LOAD, null);
    }

    public BigqueryLoadDelegate(BigqueryConnectionRegistry registry) {
        super(BigqueryAction.LOAD, registry);
    }
}
