/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ALLOW_EMPTY;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ALLOW_MISSING;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ALLOW_OPERATORS_IN_VALUES;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.COMMON;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.CONFLICTS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.CONFLICT_ERROR_CODE;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.COUNT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.DELETED;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.DESCENDING;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.DESIGN_DOC;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.DOCUMENT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.DOCUMENTS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.END_KEY;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.FAILED;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.FAILURES;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.FAIL_ON_ERROR;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.FIELDS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.FOUND;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.GROUP;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.GROUP_LEVEL;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.HAS_MORE;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ID;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.INCLUDE_DOCS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.INCLUSIVE_END;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.KEY;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.KEYS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.LIMIT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.OFFSET;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.REDUCE;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.RESULT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.RESULTS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.RESULT_AS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.RESULT_FORMAT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.REV;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.SELECTOR;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.SKIP;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.SORT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.START_KEY;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.TOTAL_ROWS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.USE_INDEX;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.WARNING;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.WRITTEN;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum CouchDbOperation {
    GET("couchdb-get", Set.of(ID, REV, ALLOW_MISSING, RESULT_AS), Set.of(FOUND, RESULT, ID, REV)),
    PUT("couchdb-put", Set.of(ID, REV, DOCUMENT, CONFLICT_ERROR_CODE, ALLOW_OPERATORS_IN_VALUES), Set.of(ID, REV)),
    DELETE("couchdb-delete", Set.of(ID, REV, ALLOW_MISSING, CONFLICT_ERROR_CODE), Set.of(DELETED, ID, REV)),
    BULK(
            "couchdb-bulk",
            Set.of(DOCUMENTS, FAIL_ON_ERROR, ALLOW_OPERATORS_IN_VALUES),
            Set.of(WRITTEN, FAILED, FAILURES, CONFLICTS, RESULTS)),
    FIND(
            "couchdb-find",
            Set.of(
                    SELECTOR,
                    FIELDS,
                    SORT,
                    LIMIT,
                    SKIP,
                    USE_INDEX,
                    RESULT_FORMAT,
                    RESULT_AS,
                    ALLOW_EMPTY,
                    ALLOW_OPERATORS_IN_VALUES),
            Set.of(RESULT, COUNT, HAS_MORE, WARNING)),
    VIEW(
            "couchdb-view",
            Set.of(
                    DESIGN_DOC,
                    CouchDbParameters.VIEW,
                    KEY,
                    KEYS,
                    START_KEY,
                    END_KEY,
                    INCLUSIVE_END,
                    DESCENDING,
                    LIMIT,
                    SKIP,
                    INCLUDE_DOCS,
                    REDUCE,
                    GROUP,
                    GROUP_LEVEL,
                    RESULT_AS,
                    ALLOW_OPERATORS_IN_VALUES),
            Set.of(RESULT, COUNT, HAS_MORE, TOTAL_ROWS, OFFSET));

    private final String connectorId;
    private final Set<String> inputs;
    private final Set<String> outputs;

    CouchDbOperation(String connectorId, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Inputs specific to this operation; {@link CouchDbParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters; every call returns each of them (some may be {@code null}). */
    public Set<String> outputs() {
        return outputs;
    }

    boolean reads(String input) {
        return COMMON.contains(input) || inputs.contains(input);
    }
}
