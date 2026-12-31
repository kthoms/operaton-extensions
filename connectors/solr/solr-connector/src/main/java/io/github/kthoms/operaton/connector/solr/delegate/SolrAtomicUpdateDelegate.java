/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.delegate;

import io.github.kthoms.operaton.connector.solr.SolrOperation;

/**
 * Java delegate alternative to the {@code solr-atomic-update} connector: the fields are the connector's inputs (see the README),
 * plus a {@code <output>Variable} field per output. See {@link AbstractSolrDelegate} for the rules.
 */
public class SolrAtomicUpdateDelegate extends AbstractSolrDelegate {

    public SolrAtomicUpdateDelegate() {
        super(SolrOperation.ATOMIC_UPDATE);
    }
}
