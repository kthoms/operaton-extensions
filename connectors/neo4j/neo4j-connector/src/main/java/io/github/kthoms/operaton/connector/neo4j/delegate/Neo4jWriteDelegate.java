/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.delegate;

import io.github.kthoms.operaton.connector.neo4j.Neo4jOperation;

/**
 * Java delegate alternative to the {@code neo4j-write} connector. Fields: {@code connection}, {@code database},
 * {@code query} (required, literal text), {@code parameters}, {@code timeout}, {@code maxRows}; outputs {@code countersVariable}, {@code resultVariable}, {@code countVariable}, {@code truncatedVariable}, {@code columnsVariable}. Same semantics as the
 * connector inputs; see {@link AbstractNeo4jDelegate} for the output variable fields and the rules for the query.
 */
public class Neo4jWriteDelegate extends AbstractNeo4jDelegate {

    public Neo4jWriteDelegate() {
        super(Neo4jOperation.WRITE);
    }
}
