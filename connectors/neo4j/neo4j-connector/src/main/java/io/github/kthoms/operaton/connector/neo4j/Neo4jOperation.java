/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum Neo4jOperation {
    QUERY(
            "neo4j-query",
            Set.of(Neo4jParameters.MAX_ROWS, Neo4jParameters.TRUNCATE, Neo4jParameters.EMPTY_RESULT_ERROR_CODE),
            Set.of(Neo4jParameters.RESULT, Neo4jParameters.COUNT, Neo4jParameters.TRUNCATED, Neo4jParameters.COLUMNS)),
    WRITE(
            "neo4j-write",
            Set.of(Neo4jParameters.MAX_ROWS),
            Set.of(
                    Neo4jParameters.COUNTERS,
                    Neo4jParameters.RESULT,
                    Neo4jParameters.COUNT,
                    Neo4jParameters.TRUNCATED,
                    Neo4jParameters.COLUMNS)),
    VALUE(
            "neo4j-value",
            Set.of(Neo4jParameters.ALLOW_EMPTY, Neo4jParameters.EMPTY_RESULT_ERROR_CODE),
            Set.of(Neo4jParameters.VALUE));

    private final String connectorId;
    private final Set<String> inputs;
    private final Set<String> outputs;

    Neo4jOperation(String connectorId, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Inputs specific to this operation; {@link Neo4jParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters. */
    public Set<String> outputs() {
        return outputs;
    }

    boolean reads(String input) {
        return Neo4jParameters.COMMON.contains(input) || inputs.contains(input);
    }
}
