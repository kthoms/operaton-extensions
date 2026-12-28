/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.delegate;

import io.github.kthoms.operaton.connector.neo4j.Neo4jOperation;

/**
 * Java delegate alternative to the {@code neo4j-query} connector. Fields: {@code connection}, {@code database},
 * {@code query} (required, literal text), {@code parameters}, {@code timeout}, {@code maxRows}, {@code truncate}, {@code emptyResultErrorCode}; outputs {@code resultVariable} (required), {@code countVariable}, {@code truncatedVariable}, {@code columnsVariable}. Same semantics as the
 * connector inputs; see {@link AbstractNeo4jDelegate} for the output variable fields and the rules for the query.
 */
public class Neo4jQueryDelegate extends AbstractNeo4jDelegate {

    public Neo4jQueryDelegate() {
        super(Neo4jOperation.QUERY);
    }
}
