/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum OpenSearchOperation {
    INDEX(
            "opensearch-index",
            Set.of(
                    OpenSearchParameters.ID,
                    OpenSearchParameters.DOCUMENT,
                    OpenSearchParameters.CREATE_ONLY,
                    OpenSearchParameters.ROUTING,
                    OpenSearchParameters.REFRESH),
            Set.of(
                    OpenSearchParameters.ID,
                    OpenSearchParameters.INDEX,
                    OpenSearchParameters.RESULT,
                    OpenSearchParameters.VERSION,
                    OpenSearchParameters.SEQ_NO,
                    OpenSearchParameters.PRIMARY_TERM)),
    GET(
            "opensearch-get",
            Set.of(
                    OpenSearchParameters.ID,
                    OpenSearchParameters.ROUTING,
                    OpenSearchParameters.SOURCE_INCLUDES,
                    OpenSearchParameters.SOURCE_EXCLUDES,
                    OpenSearchParameters.ALLOW_MISSING,
                    OpenSearchParameters.RESULT_AS),
            Set.of(
                    OpenSearchParameters.FOUND,
                    OpenSearchParameters.RESULT,
                    OpenSearchParameters.ID,
                    OpenSearchParameters.VERSION,
                    OpenSearchParameters.SEQ_NO,
                    OpenSearchParameters.PRIMARY_TERM)),
    UPDATE(
            "opensearch-update",
            Set.of(
                    OpenSearchParameters.ID,
                    OpenSearchParameters.DOCUMENT,
                    OpenSearchParameters.SCRIPT,
                    OpenSearchParameters.UPSERT,
                    OpenSearchParameters.DOC_AS_UPSERT,
                    OpenSearchParameters.RETRY_ON_CONFLICT,
                    OpenSearchParameters.ROUTING,
                    OpenSearchParameters.REFRESH),
            Set.of(
                    OpenSearchParameters.ID,
                    OpenSearchParameters.RESULT,
                    OpenSearchParameters.VERSION,
                    OpenSearchParameters.SEQ_NO,
                    OpenSearchParameters.PRIMARY_TERM)),
    DELETE(
            "opensearch-delete",
            Set.of(
                    OpenSearchParameters.ID,
                    OpenSearchParameters.QUERY,
                    OpenSearchParameters.PROCEED_ON_CONFLICTS,
                    OpenSearchParameters.IGNORE_UNAVAILABLE,
                    OpenSearchParameters.ROUTING,
                    OpenSearchParameters.REFRESH),
            Set.of(
                    OpenSearchParameters.RESULT,
                    OpenSearchParameters.DELETED,
                    OpenSearchParameters.TOTAL,
                    OpenSearchParameters.VERSION_CONFLICTS)),
    SEARCH(
            "opensearch-search",
            Set.of(
                    OpenSearchParameters.QUERY,
                    OpenSearchParameters.SORT,
                    OpenSearchParameters.FROM,
                    OpenSearchParameters.SIZE,
                    OpenSearchParameters.SOURCE_INCLUDES,
                    OpenSearchParameters.SOURCE_EXCLUDES,
                    OpenSearchParameters.AGGREGATIONS,
                    OpenSearchParameters.RESULT_FORMAT,
                    OpenSearchParameters.RESULT_AS,
                    OpenSearchParameters.INCLUDE_ID,
                    OpenSearchParameters.ALLOW_EMPTY,
                    OpenSearchParameters.IGNORE_UNAVAILABLE,
                    OpenSearchParameters.ROUTING),
            Set.of(
                    OpenSearchParameters.RESULT,
                    OpenSearchParameters.TOTAL,
                    OpenSearchParameters.TOTAL_RELATION,
                    OpenSearchParameters.COUNT,
                    OpenSearchParameters.TOOK,
                    OpenSearchParameters.AGGREGATIONS_RESULT)),
    BULK(
            "opensearch-bulk",
            Set.of(
                    OpenSearchParameters.DOCUMENTS,
                    OpenSearchParameters.ACTION,
                    OpenSearchParameters.ID_FIELD,
                    OpenSearchParameters.BATCH_SIZE,
                    OpenSearchParameters.FAIL_ON_ERROR,
                    OpenSearchParameters.ROUTING,
                    OpenSearchParameters.REFRESH),
            Set.of(
                    OpenSearchParameters.INDEXED,
                    OpenSearchParameters.FAILED,
                    OpenSearchParameters.FAILURES,
                    OpenSearchParameters.IDS));

    private final String connectorId;
    private final Set<String> inputs;
    private final Set<String> outputs;

    OpenSearchOperation(String connectorId, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Inputs specific to this operation; {@link OpenSearchParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters. */
    public Set<String> outputs() {
        return outputs;
    }

    boolean reads(String input) {
        return OpenSearchParameters.COMMON.contains(input) || inputs.contains(input);
    }
}
