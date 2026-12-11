/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum ElasticsearchOperation {
    INDEX(
            "elasticsearch-index",
            Set.of(
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.DOCUMENT,
                    ElasticsearchParameters.CREATE_ONLY,
                    ElasticsearchParameters.ROUTING,
                    ElasticsearchParameters.REFRESH),
            Set.of(
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.INDEX,
                    ElasticsearchParameters.RESULT,
                    ElasticsearchParameters.VERSION,
                    ElasticsearchParameters.SEQ_NO,
                    ElasticsearchParameters.PRIMARY_TERM)),
    GET(
            "elasticsearch-get",
            Set.of(
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.ROUTING,
                    ElasticsearchParameters.SOURCE_INCLUDES,
                    ElasticsearchParameters.SOURCE_EXCLUDES,
                    ElasticsearchParameters.ALLOW_MISSING,
                    ElasticsearchParameters.RESULT_AS),
            Set.of(
                    ElasticsearchParameters.FOUND,
                    ElasticsearchParameters.RESULT,
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.VERSION,
                    ElasticsearchParameters.SEQ_NO,
                    ElasticsearchParameters.PRIMARY_TERM)),
    UPDATE(
            "elasticsearch-update",
            Set.of(
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.DOCUMENT,
                    ElasticsearchParameters.SCRIPT,
                    ElasticsearchParameters.UPSERT,
                    ElasticsearchParameters.DOC_AS_UPSERT,
                    ElasticsearchParameters.RETRY_ON_CONFLICT,
                    ElasticsearchParameters.ROUTING,
                    ElasticsearchParameters.REFRESH),
            Set.of(
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.RESULT,
                    ElasticsearchParameters.VERSION,
                    ElasticsearchParameters.SEQ_NO,
                    ElasticsearchParameters.PRIMARY_TERM)),
    DELETE(
            "elasticsearch-delete",
            Set.of(
                    ElasticsearchParameters.ID,
                    ElasticsearchParameters.QUERY,
                    ElasticsearchParameters.PROCEED_ON_CONFLICTS,
                    ElasticsearchParameters.IGNORE_UNAVAILABLE,
                    ElasticsearchParameters.ROUTING,
                    ElasticsearchParameters.REFRESH),
            Set.of(
                    ElasticsearchParameters.RESULT,
                    ElasticsearchParameters.DELETED,
                    ElasticsearchParameters.TOTAL,
                    ElasticsearchParameters.VERSION_CONFLICTS)),
    SEARCH(
            "elasticsearch-search",
            Set.of(
                    ElasticsearchParameters.QUERY,
                    ElasticsearchParameters.SORT,
                    ElasticsearchParameters.FROM,
                    ElasticsearchParameters.SIZE,
                    ElasticsearchParameters.SOURCE_INCLUDES,
                    ElasticsearchParameters.SOURCE_EXCLUDES,
                    ElasticsearchParameters.AGGREGATIONS,
                    ElasticsearchParameters.RESULT_FORMAT,
                    ElasticsearchParameters.RESULT_AS,
                    ElasticsearchParameters.INCLUDE_ID,
                    ElasticsearchParameters.ALLOW_EMPTY,
                    ElasticsearchParameters.IGNORE_UNAVAILABLE,
                    ElasticsearchParameters.ROUTING),
            Set.of(
                    ElasticsearchParameters.RESULT,
                    ElasticsearchParameters.TOTAL,
                    ElasticsearchParameters.TOTAL_RELATION,
                    ElasticsearchParameters.COUNT,
                    ElasticsearchParameters.TOOK,
                    ElasticsearchParameters.AGGREGATIONS_RESULT)),
    BULK(
            "elasticsearch-bulk",
            Set.of(
                    ElasticsearchParameters.DOCUMENTS,
                    ElasticsearchParameters.ACTION,
                    ElasticsearchParameters.ID_FIELD,
                    ElasticsearchParameters.BATCH_SIZE,
                    ElasticsearchParameters.FAIL_ON_ERROR,
                    ElasticsearchParameters.ROUTING,
                    ElasticsearchParameters.REFRESH),
            Set.of(
                    ElasticsearchParameters.INDEXED,
                    ElasticsearchParameters.FAILED,
                    ElasticsearchParameters.FAILURES,
                    ElasticsearchParameters.IDS));

    private final String connectorId;
    private final Set<String> inputs;
    private final Set<String> outputs;

    ElasticsearchOperation(String connectorId, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Inputs specific to this operation; {@link ElasticsearchParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters. */
    public Set<String> outputs() {
        return outputs;
    }

    boolean reads(String input) {
        return ElasticsearchParameters.COMMON.contains(input) || inputs.contains(input);
    }
}
