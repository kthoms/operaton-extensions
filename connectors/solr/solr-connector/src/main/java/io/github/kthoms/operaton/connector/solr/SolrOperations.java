/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static io.github.kthoms.operaton.connector.solr.SolrParameters.ALLOW_EMPTY;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.COLLECTION;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.COMMIT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.COMMIT_WITHIN;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.CONNECTION;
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
import static io.github.kthoms.operaton.connector.solr.SolrParameters.QUERY;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.RESULT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.RESULT_AS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.RESULT_FORMAT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.ROWS;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.SORT;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.START;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.UPDATE;
import static io.github.kthoms.operaton.connector.solr.SolrParameters.VERSION;

import io.github.kthoms.operaton.connector.solr.internal.DocumentValues;
import io.github.kthoms.operaton.connector.solr.internal.ResultValues;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.apache.solr.client.solrj.SolrRequest;
import org.apache.solr.client.solrj.request.AbstractUpdateRequest;
import org.apache.solr.client.solrj.request.QueryRequest;
import org.apache.solr.client.solrj.request.UpdateRequest;
import org.apache.solr.client.solrj.response.FacetField;
import org.apache.solr.client.solrj.response.QueryResponse;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.SolrInputDocument;
import org.apache.solr.common.params.CommonParams;
import org.apache.solr.common.params.FacetParams;
import org.apache.solr.common.params.ModifiableSolrParams;
import org.apache.solr.common.util.NamedList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the {@link SolrOperation}s against the connections of a {@link SolrClientRegistry}. Used by the connectors, the
 * delegates and directly from Java. Stateless apart from the registry; thread-safe.
 *
 * <p>Every input is checked before the request is sent, so an invalid input never reaches Solr. After Solr confirmed a
 * write, the call returns only what was computed before it ({@code count} of {@code solr-add}), so nothing can fail it
 * any more (ERR-9).
 */
public final class SolrOperations {

    private static final Logger LOG = LoggerFactory.getLogger(SolrOperations.class);

    /** Largest {@code facetLimit}. */
    static final int MAX_FACET_LIMIT = 1000;

    private static final Pattern KEYED_FACET_QUERY = Pattern.compile("^\\s*\\{![^}]*\\bkey\\s*=");
    private static final int DEFAULT_FACET_LIMIT = 100;
    private static final int DEFAULT_FACET_MIN_COUNT = 1;
    private static final long MAX_COMMIT_WITHIN_MILLIS = 86_400_000L;

    private final SolrClientRegistry registry;

    public SolrOperations(SolrClientRegistry registry) {
        this.registry = registry;
    }

    /** Operations on the registry of the current process engine (or the shared one). */
    public static SolrOperations current() {
        return SolrConnectors.operations();
    }

    /**
     * Runs one operation.
     *
     * @param inputs the inputs, see {@link SolrParameters}; a name the operation does not read fails
     * @return the outputs of the operation, see {@link SolrOperation#outputs()}
     * @throws SolrConnectorException on invalid input and on every failure of Solr
     */
    public Map<String, Object> execute(SolrOperation operation, Map<String, Object> inputs) {
        for (String name : inputs.keySet()) {
            if (!operation.reads(name)) {
                throw new SolrConnectorException((SolrParameters.isKnownInput(name)
                                ? "Input '" + name + "' is not used by "
                                : "Unknown input '" + SolrConnection.shorten(name, 80) + "' for ")
                        + operation.connectorId() + "; inputs: " + SolrParameters.COMMON + " and "
                        + operation.inputs());
            }
        }
        SolrConnection connection = registry.connection(SolrParameters.text(inputs.get(CONNECTION)));
        String collection = collection(connection, inputs);
        return switch (operation) {
            case ADD -> add(connection, collection, inputs);
            case ATOMIC_UPDATE -> atomicUpdate(connection, collection, inputs);
            case DELETE -> delete(connection, collection, inputs);
            case QUERY -> query(connection, collection, inputs);
        };
    }

    private Map<String, Object> add(SolrConnection c, String collection, Map<String, Object> in) {
        Object single = in.get(DOCUMENT);
        Object many = in.get(DOCUMENTS);
        if ((single == null) == (many == null)) {
            throw new SolrConnectorException("solr-add needs exactly one of 'document' or 'documents'");
        }
        List<SolrInputDocument> documents = new ArrayList<>();
        if (single != null) {
            documents.add(DocumentValues.document("'document'", single));
        } else {
            if (!(many instanceof Collection<?> list)) {
                throw new SolrConnectorException("'documents' must be a list of maps, but is a "
                        + many.getClass().getName());
            }
            if (list.isEmpty()) {
                throw new SolrConnectorException("'documents' is empty");
            }
            if (list.size() > c.maxBatchSize()) {
                throw new SolrConnectorException("'documents' has " + list.size() + " documents, more than the"
                        + " max-batch-size (" + c.maxBatchSize() + ") of connection '" + c.name() + "'");
            }
            for (Object document : list) {
                documents.add(DocumentValues.document("'documents'[" + documents.size() + "]", document));
            }
        }
        UpdateRequest request = new UpdateRequest();
        request.add(documents);
        commit(request, c, in);
        c.call(SolrOperation.ADD.connectorId(), collection, request, true);
        LOG.debug(
                "solr-add: {} documents sent to collection '{}' of connection '{}'",
                documents.size(),
                collection,
                c.name());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(COUNT, documents.size());
        return out;
    }

    private Map<String, Object> atomicUpdate(SolrConnection c, String collection, Map<String, Object> in) {
        String id = SolrParameters.text(in.get(ID));
        if (id == null) {
            throw new SolrConnectorException("Input 'id' is required for solr-atomic-update");
        }
        Long version = SolrParameters.longValue(VERSION, in.get(VERSION));
        if (version != null && version == 0) {
            throw new SolrConnectorException("'version' must not be 0: give the document's _version_, 1 (the document"
                    + " must exist) or a negative number (it must not exist)");
        }
        SolrInputDocument document = DocumentValues.atomicUpdate(c.idField(), id, in.get(UPDATE), version);
        UpdateRequest request = new UpdateRequest();
        request.add(document);
        commit(request, c, in);
        c.call(SolrOperation.ATOMIC_UPDATE.connectorId(), collection, request, true);
        return new LinkedHashMap<>();
    }

    private Map<String, Object> delete(SolrConnection c, String collection, Map<String, Object> in) {
        Object ids = in.get(IDS);
        String query = SolrParameters.text(in.get(QUERY));
        if ((ids == null) == (query == null)) {
            throw new SolrConnectorException("solr-delete needs exactly one of 'ids' or 'query'");
        }
        UpdateRequest request = new UpdateRequest();
        if (ids != null) {
            if (in.containsKey(PARAMETERS)) {
                throw new SolrConnectorException("'parameters' is only used with 'query'");
            }
            List<String> list = idList(ids);
            if (list.size() > c.maxBatchSize()) {
                throw new SolrConnectorException("'ids' has " + list.size() + " ids, more than the max-batch-size ("
                        + c.maxBatchSize() + ") of connection '" + c.name() + "'");
            }
            request.deleteById(list);
        } else {
            Map<String, List<String>> values = SolrParameters.requestParameters(in.get(PARAMETERS));
            SolrParameters.checkReferences(QUERY, query, values);
            checkQueryTexts(c, query, null, null, values);
            request.deleteByQuery(query);
            ModifiableSolrParams params = request.getParams();
            values.forEach((name, value) -> params.set(name, value.toArray(String[]::new)));
            params.set("expandMacros", false);
        }
        commit(request, c, in);
        c.call(SolrOperation.DELETE.connectorId(), collection, request, true);
        return new LinkedHashMap<>();
    }

    private static List<String> idList(Object ids) {
        List<String> list = new ArrayList<>();
        if (ids instanceof Collection<?> collection) {
            for (Object id : collection) {
                list.add(id == null ? null : id.toString());
            }
        } else if (ids instanceof CharSequence || ids instanceof Number) {
            list.add(ids.toString());
        } else {
            throw new SolrConnectorException("'ids' must be a text, a number or a list of ids, but is a "
                    + ids.getClass().getName());
        }
        if (list.isEmpty()) {
            throw new SolrConnectorException("'ids' is empty");
        }
        for (String id : list) {
            if (id == null || id.isBlank()) {
                throw new SolrConnectorException("'ids' contains an empty id");
            }
        }
        return list;
    }

    private Map<String, Object> query(SolrConnection c, String collection, Map<String, Object> in) {
        ResultFormat format =
                in.get(RESULT_FORMAT) == null ? ResultFormat.DOCUMENTS : ResultFormat.parse(in.get(RESULT_FORMAT));
        boolean allowEmpty = SolrParameters.bool(ALLOW_EMPTY, in.get(ALLOW_EMPTY), false);
        if (allowEmpty && format != ResultFormat.SINGLE_DOCUMENT) {
            throw new SolrConnectorException("'allowEmpty' is only used with resultFormat singleDocument");
        }
        boolean json = resultAsJson(in.get(RESULT_AS));

        ModifiableSolrParams params = new ModifiableSolrParams();
        // a literal query text is never macro-expanded by Solr (${p_x}); only $p_x references in local parameters work
        params.set("expandMacros", false);
        // first the values, so that a fixed parameter below can never be replaced by one of them
        Map<String, List<String>> values = SolrParameters.requestParameters(in.get(PARAMETERS));
        values.forEach((name, value) -> params.set(name, value.toArray(String[]::new)));
        String query = SolrParameters.text(in.get(QUERY));
        SolrParameters.checkReferences(QUERY, query, values);
        params.set(CommonParams.Q, query == null ? "*:*" : query);
        List<String> filters = SolrParameters.texts(FILTER_QUERIES, in.get(FILTER_QUERIES));
        if (filters != null) {
            for (String filter : filters) {
                SolrParameters.checkReferences(FILTER_QUERIES, filter, values);
            }
            params.set(CommonParams.FQ, filters.toArray(String[]::new));
        }
        List<String> fields = SolrParameters.returnedFields(FIELDS, in.get(FIELDS));
        if (fields != null) {
            params.set(CommonParams.FL, String.join(",", fields));
        }
        String sort = SolrParameters.sort(SORT, in.get(SORT));
        if (sort != null) {
            params.set(CommonParams.SORT, sort);
        }
        Integer start = SolrParameters.integer(START, in.get(START));
        Integer rows = SolrParameters.integer(ROWS, in.get(ROWS));
        if (format == ResultFormat.SINGLE_DOCUMENT) {
            if (rows != null || start != null) {
                throw new SolrConnectorException("'rows' and 'start' are not used with resultFormat singleDocument");
            }
            rows = 1;
        } else if (rows == null) {
            rows = c.defaultRows();
        }
        if (rows > c.maxRows()) {
            throw new SolrConnectorException("'rows' must be between 0 and the max-rows (" + c.maxRows()
                    + ") of connection '" + c.name() + "', but is " + rows);
        }
        params.set(CommonParams.START, start == null ? 0 : start);
        params.set(CommonParams.ROWS, rows);

        List<String> facetFields = SolrParameters.facetFields(FACET_FIELDS, in.get(FACET_FIELDS));
        List<String> facetQueries = SolrParameters.texts(FACET_QUERIES, in.get(FACET_QUERIES));
        boolean facets = facetFields != null || facetQueries != null;
        if (!facets && (in.get(FACET_LIMIT) != null || in.get(FACET_MIN_COUNT) != null)) {
            throw new SolrConnectorException(
                    "'facetLimit' and 'facetMinCount' are only used with 'facetFields' or" + " 'facetQueries'");
        }
        if (facets) {
            Integer limit = SolrParameters.integer(FACET_LIMIT, in.get(FACET_LIMIT));
            int facetLimit = limit == null ? DEFAULT_FACET_LIMIT : limit;
            if (facetLimit < 1 || facetLimit > MAX_FACET_LIMIT) {
                throw new SolrConnectorException(
                        "'facetLimit' must be between 1 and " + MAX_FACET_LIMIT + ", but is " + facetLimit);
            }
            Integer minCount = SolrParameters.integer(FACET_MIN_COUNT, in.get(FACET_MIN_COUNT));
            params.set(FacetParams.FACET, true);
            params.set(FacetParams.FACET_LIMIT, facetLimit);
            params.set(FacetParams.FACET_MINCOUNT, minCount == null ? DEFAULT_FACET_MIN_COUNT : minCount);
            if (facetFields != null) {
                params.set(FacetParams.FACET_FIELD, facetFields.toArray(String[]::new));
            }
            if (facetQueries != null) {
                for (String facetQuery : facetQueries) {
                    SolrParameters.checkReferences(FACET_QUERIES, facetQuery, values);
                    if (KEYED_FACET_QUERY.matcher(facetQuery).find()) {
                        // Solr labels the count with the key, not with the query text the counts are looked up by
                        throw new SolrConnectorException("'facetQueries' does not support the local parameter 'key'"
                                + " (Solr answers under that key); remove it from facet query "
                                + (facetQueries.indexOf(facetQuery) + 1));
                    }
                }
                params.set(FacetParams.FACET_QUERY, facetQueries.toArray(String[]::new));
            }
        }

        checkQueryTexts(c, query, filters, facetQueries, values);
        QueryRequest request = new QueryRequest(params, SolrRequest.METHOD.POST);
        NamedList<Object> answer = c.call(SolrOperation.QUERY.connectorId(), collection, request, false);
        QueryResponse response = new QueryResponse(answer);
        NamedList<?> header = response.getHeader();
        if (header != null && Boolean.TRUE.equals(header.get("partialResults"))) {
            throw new SolrConnectorException("solr-query on collection '" + collection + "' (connection '" + c.name()
                    + "') returned partial results (a shard failed or a time limit was reached); a partial result"
                    + " is never returned");
        }
        SolrDocumentList results = response.getResults();
        if (results == null) {
            throw new SolrConnectorException("solr-query on collection '" + collection + "' (connection '" + c.name()
                    + "') returned an answer without documents (is the request handler a search handler?)");
        }
        List<Map<String, Object>> documents = ResultValues.documents(results);

        Map<String, Object> out = new LinkedHashMap<>();
        if (format == ResultFormat.SINGLE_DOCUMENT) {
            if (results.getNumFound() > 1) {
                throw new SolrConnectorException("solr-query with resultFormat singleDocument matched "
                        + results.getNumFound() + " documents in collection '" + collection + "'; expected at most"
                        + " one");
            }
            if (documents.isEmpty() && !allowEmpty) {
                throw new SolrConnectorException("solr-query with resultFormat singleDocument matched no document in"
                        + " collection '" + collection + "'; set allowEmpty to accept that");
            }
            Object document = documents.isEmpty() ? null : documents.get(0);
            out.put(RESULT, json && document != null ? SpinJson.of(document) : document);
        } else {
            out.put(RESULT, json ? SpinJson.of(documents) : documents);
        }
        out.put(NUM_FOUND, results.getNumFound());
        out.put(COUNT, documents.size());
        Map<String, Object> facetCounts = null;
        Map<String, Object> queryCounts = null;
        if (facetFields != null) {
            facetCounts = new LinkedHashMap<>();
            List<FacetField> answered = response.getFacetFields() == null ? List.of() : response.getFacetFields();
            for (FacetField field : answered) {
                Map<String, Long> counts = new LinkedHashMap<>();
                for (FacetField.Count count : field.getValues()) {
                    counts.put(count.getName(), count.getCount());
                }
                facetCounts.put(field.getName(), counts);
            }
            for (String field : facetFields) {
                if (!facetCounts.containsKey(field)) {
                    throw new SolrConnectorException("solr-query on collection '" + collection + "' returned no facet"
                            + " counts for field '" + field + "'");
                }
            }
        }
        if (facetQueries != null) {
            queryCounts = new LinkedHashMap<>();
            Map<String, Integer> answered = response.getFacetQuery() == null ? Map.of() : response.getFacetQuery();
            for (String facetQuery : facetQueries) {
                Integer count = answered.get(facetQuery);
                if (count == null) {
                    throw new SolrConnectorException("solr-query on collection '" + collection + "' returned no count"
                            + " for facet query " + (facetQueries.indexOf(facetQuery) + 1));
                }
                queryCounts.put(facetQuery, count.longValue());
            }
        }
        out.put(FACETS, json && facetCounts != null ? SpinJson.of(facetCounts) : facetCounts);
        out.put(FACET_QUERY_COUNTS, json && queryCounts != null ? SpinJson.of(queryCounts) : queryCounts);
        return out;
    }

    /** Checks every query text of a call (and the parameter values) against the allowed collections (fromIndex). */
    private static void checkQueryTexts(
            SolrConnection c,
            String query,
            List<String> filters,
            List<String> facetQueries,
            Map<String, List<String>> values) {
        c.checkQueryText(query);
        for (List<String> texts : Arrays.asList(filters, facetQueries)) {
            if (texts != null) {
                texts.forEach(c::checkQueryText);
            }
        }
        values.values().forEach(list -> list.forEach(c::checkQueryText));
    }

    /** Applies the commit policy of the call (or the connection's) to an update request. */
    private static void commit(AbstractUpdateRequest request, SolrConnection c, Map<String, Object> in) {
        CommitPolicy policy = in.get(COMMIT) == null ? null : CommitPolicy.parse(in.get(COMMIT));
        Long within = SolrParameters.longValue(COMMIT_WITHIN, in.get(COMMIT_WITHIN));
        if (within != null) {
            if (policy != null && policy != CommitPolicy.WITHIN) {
                throw new SolrConnectorException("'commitWithin' is only used with commit 'within', not '"
                        + policy.name().toLowerCase(Locale.ROOT) + "'");
            }
            if (within < 1 || within > MAX_COMMIT_WITHIN_MILLIS) {
                throw new SolrConnectorException(
                        "'commitWithin' must be between 1 and " + MAX_COMMIT_WITHIN_MILLIS + " ms, but is " + within);
            }
            policy = CommitPolicy.WITHIN;
        }
        if (policy == null) {
            policy = c.commit();
        }
        switch (policy) {
            case NONE -> {
                // Solr's own auto (soft) commit makes the write visible
            }
            case WITHIN -> request.setCommitWithin((int) (within != null ? within : c.commitWithinMillis()));
            case SOFT -> request.setAction(AbstractUpdateRequest.ACTION.COMMIT, true, true, true);
            case HARD -> request.setAction(AbstractUpdateRequest.ACTION.COMMIT, true, true);
        }
    }

    private static String collection(SolrConnection c, Map<String, Object> in) {
        String given = SolrParameters.text(in.get(COLLECTION));
        if (given != null) {
            String checked = SolrConnection.checkCollection(given.trim(), "'collection'");
            c.checkAllowed(checked);
            return checked;
        }
        if (c.collection() == null) {
            throw new SolrConnectorException(
                    "No 'collection' given and connection '" + c.name() + "' has no default collection");
        }
        return c.collection();
    }

    private static boolean resultAsJson(Object value) {
        if (value == null) {
            return false;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("json")) {
            return true;
        }
        if (text.equalsIgnoreCase("native")) {
            return false;
        }
        throw new SolrConnectorException(
                "'resultAs' must be native or json, but is '" + SolrConnection.shorten(text, 40) + "'");
    }
}
