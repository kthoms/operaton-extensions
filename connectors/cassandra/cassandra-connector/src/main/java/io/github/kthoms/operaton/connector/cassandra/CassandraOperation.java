/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum CassandraOperation {
    EXECUTE(
            "cassandra-execute",
            Set.of(
                    CassandraParameters.STATEMENT,
                    CassandraParameters.PARAMETERS,
                    CassandraParameters.VALUES,
                    CassandraParameters.SERIAL_CONSISTENCY_LEVEL),
            Set.of(CassandraParameters.APPLIED)),
    SELECT(
            "cassandra-select",
            Set.of(
                    CassandraParameters.STATEMENT,
                    CassandraParameters.PARAMETERS,
                    CassandraParameters.VALUES,
                    CassandraParameters.MAX_ROWS,
                    CassandraParameters.PAGED,
                    CassandraParameters.PAGING_STATE,
                    CassandraParameters.RESULT_FORMAT,
                    CassandraParameters.ALLOW_EMPTY,
                    CassandraParameters.EMPTY_RESULT_ERROR_CODE),
            Set.of(
                    CassandraParameters.RESULT,
                    CassandraParameters.COUNT,
                    CassandraParameters.HAS_MORE,
                    CassandraParameters.PAGING_STATE)),
    LWT(
            "cassandra-lwt",
            Set.of(
                    CassandraParameters.STATEMENT,
                    CassandraParameters.PARAMETERS,
                    CassandraParameters.VALUES,
                    CassandraParameters.SERIAL_CONSISTENCY_LEVEL),
            Set.of(CassandraParameters.APPLIED, CassandraParameters.EXISTING)),
    BATCH(
            "cassandra-batch",
            Set.of(
                    CassandraParameters.STATEMENTS,
                    CassandraParameters.BATCH_TYPE,
                    CassandraParameters.SERIAL_CONSISTENCY_LEVEL),
            Set.of(CassandraParameters.APPLIED, CassandraParameters.STATEMENT_COUNT));

    private final String connectorId;
    private final Set<String> inputs;
    private final Set<String> outputs;

    CassandraOperation(String connectorId, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Inputs specific to this operation; {@link CassandraParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters. */
    public Set<String> outputs() {
        return outputs;
    }

    boolean reads(String input) {
        return CassandraParameters.COMMON.contains(input) || inputs.contains(input);
    }
}
