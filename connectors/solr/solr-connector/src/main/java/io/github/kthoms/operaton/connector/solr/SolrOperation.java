/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static io.github.kthoms.operaton.connector.solr.SolrParameters.ALLOW_EMPTY;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.COMMIT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.COMMIT_WITHIN;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.COUNT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.DOCUMENT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.DOCUMENTS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FACETS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FACET_FIELDS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FACET_LIMIT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FACET_MIN_COUNT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FACET_QUERIES;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FACET_QUERY_COUNTS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FIELDS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.FILTER_QUERIES;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.ID;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.IDS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.NUM_FOUND;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.PARAMETERS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.RESULT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.RESULT_AS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.RESULT_FORMAT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.ROWS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.SORT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.START;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.UPDATE;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.VERSION;

import java.util.Set;

/** The operations of the connector: its connector id, the inputs it reads and the outputs it produces. */
public enum SolrOperation {
    /** Adds documents, replacing a document with the same id. */
    ADD("solr-add", true, Set.of(DOCUMENT, DOCUMENTS, COMMIT, COMMIT_WITHIN), Set.of(COUNT)),
    /** Changes single fields of one document with Solr's atomic update operations. */
    ATOMIC_UPDATE("solr-atomic-update", true, Set.of(ID, UPDATE, VERSION, COMMIT, COMMIT_WITHIN), Set.of()),
    /** Deletes documents by id or by query. */
    DELETE("solr-delete", true, Set.of(IDS, SolrParameters.QUERY, PARAMETERS, COMMIT, COMMIT_WITHIN), Set.of()),
    /** Queries documents, with filters, fields, sorting, paging and facets. */
    QUERY(
            "solr-query",
            false,
            Set.of(
                    SolrParameters.QUERY,
                    FILTER_QUERIES,
                    FIELDS,
                    SORT,
                    START,
                    ROWS,
                    FACET_FIELDS,
                    FACET_QUERIES,
                    FACET_LIMIT,
                    FACET_MIN_COUNT,
                    PARAMETERS,
                    RESULT_FORMAT,
                    ALLOW_EMPTY,
                    RESULT_AS),
            Set.of(RESULT, NUM_FOUND, COUNT, FACETS, FACET_QUERY_COUNTS));

    private final String connectorId;
    private final boolean write;
    private final Set<String> inputs;
    private final Set<String> outputs;

    SolrOperation(String connectorId, boolean write, Set<String> inputs, Set<String> outputs) {
        this.connectorId = connectorId;
        this.write = write;
        this.inputs = inputs;
        this.outputs = outputs;
    }

    /** The id of the connector, as used in {@code <operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }

    /** Whether the operation changes the collection. */
    public boolean write() {
        return write;
    }

    /** Inputs specific to this operation; {@link SolrParameters#COMMON} apply to all. */
    public Set<String> inputs() {
        return inputs;
    }

    /** Names of the output parameters. */
    public Set<String> outputs() {
        return outputs;
    }

    /** Whether the operation reads the input {@code name}. */
    public boolean reads(String name) {
        return SolrParameters.COMMON.contains(name) || inputs.contains(name);
    }
}
