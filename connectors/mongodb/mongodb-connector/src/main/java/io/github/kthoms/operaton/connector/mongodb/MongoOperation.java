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
package io.github.kthoms.operaton.connector.mongodb;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum MongoOperation {
    FIND(
            "mongodb-find",
            Set.of(
                    MongoParameters.FILTER,
                    MongoParameters.PROJECTION,
                    MongoParameters.SORT,
                    MongoParameters.SKIP,
                    MongoParameters.MAX_DOCUMENTS,
                    MongoParameters.TRUNCATE,
                    MongoParameters.RESULT_FORMAT,
                    MongoParameters.RESULT_AS,
                    MongoParameters.DECIMALS_AS_STRINGS,
                    MongoParameters.ALLOW_EMPTY,
                    MongoParameters.EMPTY_RESULT_ERROR_CODE),
            Set.of(MongoParameters.RESULT, MongoParameters.COUNT, MongoParameters.TRUNCATED)),
    INSERT(
            "mongodb-insert",
            Set.of(MongoParameters.DOCUMENT, MongoParameters.DOCUMENTS, MongoParameters.ORDERED),
            Set.of(MongoParameters.INSERTED_ID, MongoParameters.INSERTED_IDS, MongoParameters.INSERTED_COUNT)),
    UPDATE(
            "mongodb-update",
            Set.of(
                    MongoParameters.FILTER,
                    MongoParameters.UPDATE,
                    MongoParameters.UPSERT,
                    MongoParameters.MANY,
                    MongoParameters.ARRAY_FILTERS),
            Set.of(MongoParameters.MATCHED_COUNT, MongoParameters.MODIFIED_COUNT, MongoParameters.UPSERTED_ID)),
    DELETE(
            "mongodb-delete",
            Set.of(MongoParameters.FILTER, MongoParameters.MANY),
            Set.of(MongoParameters.DELETED_COUNT)),
    AGGREGATE(
            "mongodb-aggregate",
            Set.of(
                    MongoParameters.PIPELINE,
                    MongoParameters.MAX_DOCUMENTS,
                    MongoParameters.TRUNCATE,
                    MongoParameters.RESULT_FORMAT,
                    MongoParameters.RESULT_AS,
                    MongoParameters.DECIMALS_AS_STRINGS,
                    MongoParameters.ALLOW_EMPTY,
                    MongoParameters.EMPTY_RESULT_ERROR_CODE),
            Set.of(MongoParameters.RESULT, MongoParameters.COUNT, MongoParameters.TRUNCATED)),
    COUNT("mongodb-count", Set.of(MongoParameters.FILTER, MongoParameters.ESTIMATED), Set.of(MongoParameters.COUNT));

    private final String connectorId;
    private final Set<String> inputs;
    private final Set<String> outputs;

    MongoOperation(String connectorId, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Inputs specific to this operation; {@link MongoParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters. */
    public Set<String> outputs() {
        return outputs;
    }

    boolean reads(String input) {
        return MongoParameters.COMMON.contains(input) || inputs.contains(input);
    }
}
