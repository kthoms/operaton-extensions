/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchParameters.*;

import co.elastic.clients.elasticsearch._types.Conflicts;
import co.elastic.clients.elasticsearch._types.OpType;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch._types.Script;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import co.elastic.clients.elasticsearch.core.DeleteByQueryRequest;
import co.elastic.clients.elasticsearch.core.DeleteByQueryResponse;
import co.elastic.clients.elasticsearch.core.DeleteRequest;
import co.elastic.clients.elasticsearch.core.DeleteResponse;
import co.elastic.clients.elasticsearch.core.GetRequest;
import co.elastic.clients.elasticsearch.core.GetResponse;
import co.elastic.clients.elasticsearch.core.IndexRequest;
import co.elastic.clients.elasticsearch.core.IndexResponse;
import co.elastic.clients.elasticsearch.core.UpdateRequest;
import co.elastic.clients.elasticsearch.core.UpdateResponse;
import co.elastic.clients.elasticsearch.core.bulk.BulkOperation;
import co.elastic.clients.elasticsearch.core.bulk.BulkResponseItem;
import co.elastic.clients.json.JsonData;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.elasticsearch.internal.JsonValues;
import io.github.kthoms.operaton.connector.elasticsearch.internal.RawSearch;
import java.io.StringReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Runs the operations of the connector against Elasticsearch: validates the inputs, builds the request, calls the
 * Elasticsearch Java client and maps the answer to output parameters. Stateless apart from the registry; thread-safe.
 *
 * <p>Writes are not part of the engine transaction. Index and delete by id, update with a document and the bulk
 * {@code index} action can be repeated with the same inputs; see the README, "Write semantics".
 */
public final class ElasticsearchOperations {

    private static final JsonNode MATCH_ALL =
            JsonValues.JSON.createObjectNode().set("match_all", JsonValues.JSON.createObjectNode());
    private static final int MAX_BATCH_SIZE = 10_000;

    private final ElasticsearchClientRegistry registry;

    public ElasticsearchOperations(ElasticsearchClientRegistry registry) {
        this.registry = registry;
    }

    /**
     * Runs one operation.
     *
     * @param inputs the connector inputs (see {@link ElasticsearchOperation#inputs()})
     * @return the output parameters, always with every name of {@link ElasticsearchOperation#outputs()}
     * @throws ElasticsearchConnectorException when an input is invalid or Elasticsearch fails the request
     */
    public Map<String, Object> execute(ElasticsearchOperation operation, Map<String, Object> inputs) {
        try {
            for (String name : inputs.keySet()) {
                if (isKnownInput(name) && !operation.reads(name)) {
                    throw new ElasticsearchConnectorException("Input '" + name + "' is not read by this operation");
                }
            }
            Map<String, Object> placeholders = placeholderValues(inputs);
            rejectUnreferencedInputs(inputs);
            ElasticsearchConnection connection = registry.connection(text(inputs.get(CONNECTION)));
            return switch (operation) {
                case INDEX -> index(connection, inputs, placeholders);
                case GET -> get(connection, inputs);
                case UPDATE -> update(connection, inputs, placeholders);
                case DELETE -> delete(connection, inputs, placeholders);
                case SEARCH -> search(connection, inputs, placeholders);
                case BULK -> bulk(connection, inputs, placeholders);
            };
        } catch (ElasticsearchConnectorException e) {
            throw new ElasticsearchConnectorException(
                    operation.connectorId() + ": " + e.getMessage(), e.getStatus(), e);
        }
    }

    /** The inputs holding JSON text, in which {@code $param} placeholders may appear. */
    private static final List<String> JSON_INPUTS =
            List.of(DOCUMENT, DOCUMENTS, QUERY, SORT, AGGREGATIONS, SCRIPT, UPSERT);

    /**
     * An input that no operation reads is a placeholder value, so it must be named by a {@code $param} of this call;
     * otherwise it is a misspelt input ({@code createonly}, {@code refrsh}) that would silently lose its effect.
     * Entries of the {@code parameters} map are placeholder values by definition and need not be referenced.
     */
    private static void rejectUnreferencedInputs(Map<String, Object> inputs) {
        Set<String> referenced = new java.util.HashSet<>();
        for (String name : JSON_INPUTS) {
            if (name.equals(SORT) && isBareSortField(inputs.get(name))) {
                continue;
            }
            JsonNode node = JsonValues.toNode(name, inputs.get(name));
            if (node != null) {
                JsonValues.collectPlaceholders(node, referenced);
            }
        }
        for (String name : inputs.keySet()) {
            if (!isKnownInput(name) && !referenced.contains(name)) {
                throw new ElasticsearchConnectorException(
                        "Input '" + name + "' is not an input of this connector and no " + "{\"$param\": \"" + name
                                + "\"} refers to it (misspelt input name?)");
            }
        }
    }

    // ------------------------------------------------------------------ index

    private Map<String, Object> index(ElasticsearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, true);
        ObjectNode document = JsonValues.toObject(DOCUMENT, in.get(DOCUMENT), ph);
        if (document == null) {
            throw new ElasticsearchConnectorException("Input 'document' is required");
        }
        String id = text(in.get(ID)) == null ? null : checkedPathId(text(in.get(ID)));
        boolean createOnly = bool(CREATE_ONLY, in.get(CREATE_ONLY), false);
        if (createOnly && id == null) {
            throw new ElasticsearchConnectorException(
                    "'createOnly' needs an 'id' (without one, every document is new)");
        }
        String refresh = refresh(c, in);
        String routing = text(in.get(ROUTING));
        IndexRequest.Builder<JsonData> request = new IndexRequest.Builder<JsonData>()
                .index(index)
                .document(JsonData.fromJson(document.toString()))
                .refresh(refreshEnum(refresh));
        if (id != null) {
            request.id(id);
        }
        if (routing != null) {
            request.routing(routing);
        }
        if (createOnly) {
            request.opType(OpType.Create);
        }
        IndexRequest<JsonData> built = request.build();
        String what = (id == null ? "POST " : "PUT ") + "/" + index + "/_doc" + (id == null ? "" : "/" + id)
                + (createOnly ? "?op_type=create" : "");
        IndexResponse response = c.call(what, client -> client.index(built));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ID, response.id());
        out.put(INDEX, response.index());
        out.put(RESULT, response.result().jsonValue());
        writeMetadata(out, response.version(), response.seqNo(), response.primaryTerm());
        return out;
    }

    // ------------------------------------------------------------------ get

    private Map<String, Object> get(ElasticsearchConnection c, Map<String, Object> in) {
        String index = index(c, in, true);
        String id = checkedPathId(required(in, ID));
        boolean allowMissing = bool(ALLOW_MISSING, in.get(ALLOW_MISSING), false);
        boolean json = resultAsJson(in);
        GetRequest.Builder request = new GetRequest.Builder().index(index).id(id);
        String routing = text(in.get(ROUTING));
        if (routing != null) {
            request.routing(routing);
        }
        List<String> includes = names(SOURCE_INCLUDES, in.get(SOURCE_INCLUDES));
        List<String> excludes = names(SOURCE_EXCLUDES, in.get(SOURCE_EXCLUDES));
        if (includes != null) {
            request.sourceIncludes(includes);
        }
        if (excludes != null) {
            request.sourceExcludes(excludes);
        }
        GetRequest built = request.build();
        GetResponse<JsonData> response =
                c.call("GET /" + index + "/_doc/" + id, client -> client.get(built, JsonData.class));
        boolean found = response.found();
        if (!found && !allowMissing) {
            throw new ElasticsearchConnectorException(
                    "Document '" + id + "' not found in index '" + index
                            + "' (set allowMissing to treat that as a result)",
                    404,
                    null);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(FOUND, found);
        out.put(RESULT, found && response.source() != null ? mapped(tree(response.source()), json) : null);
        out.put(ID, id);
        if (found) {
            writeMetadata(out, response.version(), response.seqNo(), response.primaryTerm());
        } else {
            writeMetadata(out, null, null, null);
        }
        return out;
    }

    // ------------------------------------------------------------------ update

    private Map<String, Object> update(ElasticsearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, true);
        String id = checkedPathId(required(in, ID));
        ObjectNode document = JsonValues.toObject(DOCUMENT, in.get(DOCUMENT), ph);
        ObjectNode script = JsonValues.toObject(SCRIPT, in.get(SCRIPT), ph);
        ObjectNode upsert = JsonValues.toObject(UPSERT, in.get(UPSERT), ph);
        boolean docAsUpsert = bool(DOC_AS_UPSERT, in.get(DOC_AS_UPSERT), false);
        if ((document == null) == (script == null)) {
            throw new ElasticsearchConnectorException(
                    "Give exactly one of 'document' (a partial document to merge) and 'script'");
        }
        if (docAsUpsert && (document == null || upsert != null)) {
            throw new ElasticsearchConnectorException(
                    "'docAsUpsert' needs a 'document' and cannot be combined with 'upsert'");
        }
        UpdateRequest.Builder<JsonData, JsonData> request = new UpdateRequest.Builder<JsonData, JsonData>()
                .index(index)
                .id(id)
                .refresh(refreshEnum(refresh(c, in)));
        if (document != null) {
            request.doc(JsonData.fromJson(document.toString()));
        } else {
            request.script(requestPart(SCRIPT, () -> Script.of(s -> s.withJson(new StringReader(script.toString())))));
        }
        if (upsert != null) {
            request.upsert(JsonData.fromJson(upsert.toString()));
        }
        if (docAsUpsert) {
            request.docAsUpsert(true);
        }
        String routing = text(in.get(ROUTING));
        if (routing != null) {
            request.routing(routing);
        }
        Integer retries = integer(RETRY_ON_CONFLICT, in.get(RETRY_ON_CONFLICT));
        if (retries != null) {
            request.retryOnConflict(retries);
        }
        UpdateRequest<JsonData, JsonData> built = request.build();
        UpdateResponse<JsonData> response =
                c.call("POST /" + index + "/_update/" + id, client -> client.update(built, JsonData.class));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ID, response.id());
        out.put(RESULT, response.result().jsonValue());
        writeMetadata(out, response.version(), response.seqNo(), response.primaryTerm());
        return out;
    }

    // ------------------------------------------------------------------ delete

    private Map<String, Object> delete(ElasticsearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String id = text(in.get(ID)) == null ? null : checkedPathId(text(in.get(ID)));
        ObjectNode query = JsonValues.toObject(QUERY, in.get(QUERY), ph);
        if ((id == null) == (query == null)) {
            throw new ElasticsearchConnectorException(
                    "Give exactly one of 'id' (delete one document) and 'query' (delete every match; "
                            + "{\"match_all\": {}} must be written out)");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (id != null) {
            if (in.get(PROCEED_ON_CONFLICTS) != null || in.get(IGNORE_UNAVAILABLE) != null) {
                throw new ElasticsearchConnectorException(
                        "'proceedOnConflicts' and 'ignoreUnavailable' only apply to delete by 'query'");
            }
            String index = index(c, in, true);
            DeleteRequest.Builder request =
                    new DeleteRequest.Builder().index(index).id(id).refresh(refreshEnum(refresh(c, in)));
            String routing = text(in.get(ROUTING));
            if (routing != null) {
                request.routing(routing);
            }
            DeleteRequest built = request.build();
            DeleteResponse response = c.call("DELETE /" + index + "/_doc/" + id, client -> client.delete(built));
            String result = response.result().jsonValue();
            out.put(RESULT, result);
            out.put(DELETED, "deleted".equals(result) ? 1L : 0L);
            out.put(TOTAL, null);
            out.put(VERSION_CONFLICTS, null);
            return out;
        }
        String index = index(c, in, false);
        boolean proceed = bool(PROCEED_ON_CONFLICTS, in.get(PROCEED_ON_CONFLICTS), false);
        // _delete_by_query only knows a boolean refresh; wait_for is the stronger of the two, so true honours it
        boolean refresh = !"false".equals(refresh(c, in));
        DeleteByQueryRequest.Builder request = new DeleteByQueryRequest.Builder()
                .index(List.of(index.split(",")))
                .query(requestPart(QUERY, () -> Query.of(q -> q.withJson(new StringReader(query.toString())))))
                .refresh(refresh)
                .conflicts(proceed ? Conflicts.Proceed : Conflicts.Abort);
        if (ignoreUnavailable(in)) {
            request.ignoreUnavailable(true);
        }
        String routing = text(in.get(ROUTING));
        if (routing != null) {
            request.routing(routing);
        }
        DeleteByQueryRequest built = request.build();
        DeleteByQueryResponse response =
                c.call("POST /" + index + "/_delete_by_query", client -> client.deleteByQuery(built));
        long deleted = response.deleted() == null ? 0 : response.deleted();
        if (response.failures() != null && !response.failures().isEmpty()) {
            throw new ElasticsearchConnectorException(
                    response.failures().size() + " delete failure(s) in index '" + index + "' (deleted so far: "
                            + deleted + "); first: " + response.failures().get(0));
        }
        if (Boolean.TRUE.equals(response.timedOut())) {
            throw new ElasticsearchConnectorException(
                    "The delete by query on index '" + index + "' timed out after " + deleted + " deletion(s)");
        }
        out.put(RESULT, deleted > 0 ? "deleted" : "not_found");
        out.put(DELETED, deleted);
        out.put(TOTAL, response.total());
        out.put(VERSION_CONFLICTS, response.versionConflicts());
        return out;
    }

    // ------------------------------------------------------------------ search

    private Map<String, Object> search(ElasticsearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, false);
        ResultFormat format =
                in.get(RESULT_FORMAT) == null ? ResultFormat.DOCUMENTS : ResultFormat.parse(in.get(RESULT_FORMAT));
        boolean json = resultAsJson(in);
        boolean includeId = bool(INCLUDE_ID, in.get(INCLUDE_ID), false);
        boolean allowEmpty = bool(ALLOW_EMPTY, in.get(ALLOW_EMPTY), false);
        if (allowEmpty && format != ResultFormat.SINGLE_DOCUMENT) {
            throw new ElasticsearchConnectorException("'allowEmpty' only applies to resultFormat SINGLE_DOCUMENT");
        }
        Integer requested = integer(SIZE, in.get(SIZE));
        if (requested != null && requested < 1 && format == ResultFormat.SINGLE_DOCUMENT) {
            throw new ElasticsearchConnectorException("'size' must be at least 1 for resultFormat SINGLE_DOCUMENT");
        }
        int size = requested != null ? requested : format == ResultFormat.SINGLE_DOCUMENT ? 2 : c.defaultSize();
        if (size > c.maxSize()) {
            throw new ElasticsearchConnectorException("'size' " + size + " exceeds the maximum of " + c.maxSize()
                    + " hits per search of connection '" + c.name() + "' (max-size)");
        }
        Integer from = integer(FROM, in.get(FROM));

        ObjectNode request = JsonValues.JSON.createObjectNode();
        ObjectNode query = JsonValues.toObject(QUERY, in.get(QUERY), ph);
        request.set("query", query == null ? MATCH_ALL : query);
        request.put("size", size);
        if (from != null) {
            request.put("from", from);
        }
        request.put("track_total_hits", true);
        JsonNode sort = sort(in.get(SORT), ph);
        if (sort != null) {
            request.set("sort", sort);
        }
        List<String> includes = names(SOURCE_INCLUDES, in.get(SOURCE_INCLUDES));
        List<String> excludes = names(SOURCE_EXCLUDES, in.get(SOURCE_EXCLUDES));
        if (includes != null || excludes != null) {
            ObjectNode source = request.putObject("_source");
            if (includes != null) {
                includes.forEach(source.putArray("includes")::add);
            }
            if (excludes != null) {
                excludes.forEach(source.putArray("excludes")::add);
            }
        }
        ObjectNode aggregations = JsonValues.toObject(AGGREGATIONS, in.get(AGGREGATIONS), ph);
        if (aggregations != null) {
            request.set("aggs", aggregations);
        }
        // a search that skipped a failed shard would silently return an incomplete result
        Params params = new Params()
                .add("allow_partial_search_results", "false")
                .add("ignore_unavailable", ignoreUnavailable(in) ? "true" : null)
                .add("routing", text(in.get(ROUTING)));
        // The query DSL is sent as written, through the client's transport, and the answer comes back as plain JSON
        // (no typed-keys prefixes on aggregation names): a typed SearchRequest would parse the DSL into the client's
        // model, which cannot hold every query a cluster accepts.
        RawSearch.Request raw = new RawSearch.Request(
                "/" + encode(index) + "/_search", params.map(), JsonData.fromJson(request.toString()));
        JsonNode body = tree(c.call("POST /" + index + "/_search", client -> RawSearch.execute(client, raw)));
        if (body.path("timed_out").asBoolean(false)) {
            throw new ElasticsearchConnectorException(
                    "The search on index '" + index + "' timed out; the result would be incomplete");
        }

        JsonNode hits = body.path("hits").path("hits");
        long total = body.path("hits").path("total").path("value").asLong(hits.size());
        Map<String, Object> out = new LinkedHashMap<>();
        switch (format) {
            case DOCUMENTS -> {
                ArrayNode documents = JsonValues.JSON.createArrayNode();
                hits.forEach(hit -> documents.add(document(hit, includeId)));
                out.put(RESULT, mapped(documents, json));
            }
            case HITS -> {
                ArrayNode list = JsonValues.JSON.createArrayNode();
                hits.forEach(hit -> {
                    ObjectNode item = list.addObject();
                    item.set("id", hit.path("_id"));
                    item.set("index", hit.path("_index"));
                    item.set("score", hit.path("_score"));
                    item.set(
                            "source",
                            hit.path("_source").isMissingNode()
                                    ? JsonValues.JSON.createObjectNode()
                                    : hit.path("_source"));
                });
                out.put(RESULT, mapped(list, json));
            }
            case SINGLE_DOCUMENT -> {
                if (hits.size() > 1 || total > 1) {
                    throw new ElasticsearchConnectorException("resultFormat SINGLE_DOCUMENT, but the query matches "
                            + (body.path("hits")
                                            .path("total")
                                            .path("relation")
                                            .asText("eq")
                                            .equals("eq")
                                    ? ""
                                    : "at least ")
                            + total + " documents in index '" + index + "'");
                }
                if (hits.isEmpty()) {
                    if (!allowEmpty) {
                        throw new ElasticsearchConnectorException(
                                "resultFormat SINGLE_DOCUMENT, but the query matches no document in index '" + index
                                        + "' (set allowEmpty to treat that as a result)");
                    }
                    out.put(RESULT, null);
                } else {
                    out.put(RESULT, mapped(document(hits.get(0), includeId), json));
                }
            }
        }
        out.put(TOTAL, total);
        out.put(TOTAL_RELATION, body.path("hits").path("total").path("relation").asText(null));
        out.put(COUNT, hits.size());
        out.put(TOOK, body.path("took").asLong());
        JsonNode aggs = body.path("aggregations");
        out.put(AGGREGATIONS_RESULT, aggs.isMissingNode() ? null : mapped(aggs, json));
        return out;
    }

    private static JsonNode document(JsonNode hit, boolean includeId) {
        JsonNode source = hit.path("_source");
        ObjectNode document = source.isObject() ? ((ObjectNode) source).deepCopy() : JsonValues.JSON.createObjectNode();
        if (includeId) {
            document.set("_id", hit.path("_id"));
        }
        return document;
    }

    /** A sort given as a field name, optionally with a direction ({@code name} or {@code name:desc}): not JSON. */
    private static boolean isBareSortField(Object value) {
        if (value instanceof CharSequence text && !text.toString().isBlank()) {
            char first = text.toString().trim().charAt(0);
            return first != '[' && first != '{' && first != '"';
        }
        return false;
    }

    private static JsonNode sort(Object value, Map<String, Object> ph) {
        if (isBareSortField(value)) {
            String[] parts = value.toString().trim().split(":", 2);
            JsonNode field = parts.length == 1
                    ? JsonValues.JSON.getNodeFactory().textNode(parts[0])
                    : JsonValues.JSON.createObjectNode().put(parts[0], parts[1]);
            return JsonValues.JSON.createArrayNode().add(field);
        }
        JsonNode node = JsonValues.toNode(SORT, value);
        if (node == null) {
            return null;
        }
        node = JsonValues.fill(SORT, node, ph);
        if (node.isArray()) {
            return node;
        }
        if (node.isObject() || node.isTextual()) {
            return JsonValues.JSON.createArrayNode().add(node);
        }
        throw new ElasticsearchConnectorException("'sort' must be a JSON array, a sort object or a field name");
    }

    // ------------------------------------------------------------------ bulk

    private Map<String, Object> bulk(ElasticsearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, true);
        ArrayNode documents = JsonValues.toArray(DOCUMENTS, in.get(DOCUMENTS), ph);
        if (documents == null || documents.isEmpty()) {
            throw new ElasticsearchConnectorException("Input 'documents' is required and must not be empty");
        }
        String action = text(in.get(ACTION)) == null
                ? "index"
                : text(in.get(ACTION)).trim().toLowerCase(Locale.ROOT);
        if (!action.equals("index") && !action.equals("create")) {
            throw new ElasticsearchConnectorException(
                    "Unknown action '" + in.get(ACTION) + "'; supported: index, create");
        }
        String idField = text(in.get(ID_FIELD));
        Integer batchSizeInput = integer(BATCH_SIZE, in.get(BATCH_SIZE));
        int batchSize = batchSizeInput == null ? 500 : batchSizeInput;
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new ElasticsearchConnectorException(
                    "'batchSize' must be between 1 and " + MAX_BATCH_SIZE + ", but is " + batchSize);
        }
        boolean failOnError = bool(FAIL_ON_ERROR, in.get(FAIL_ON_ERROR), true);
        String refresh = refresh(c, in);
        String routing = text(in.get(ROUTING));

        // validate everything before anything is sent: a bad document must not leave a half-written bulk behind
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < documents.size(); i++) {
            JsonNode document = documents.get(i);
            if (!document.isObject()) {
                throw new ElasticsearchConnectorException(
                        "'documents'[" + i + "] must be a JSON object, but is " + document.getNodeType());
            }
            if (idField == null) {
                ids.add(null);
            } else {
                JsonNode id = document.get(idField);
                if (id == null || !id.isValueNode() || id.isNull()) {
                    throw new ElasticsearchConnectorException(
                            "'documents'[" + i + "] has no scalar field '" + idField + "' to use as its id");
                }
                try {
                    ids.add(checkedId(id.asText()));
                } catch (ElasticsearchConnectorException e) {
                    throw new ElasticsearchConnectorException("'documents'[" + i + "]: " + e.getMessage(), e);
                }
            }
        }

        long indexed = 0;
        int notSent = 0;
        List<Object> responseIds = new ArrayList<>();
        ArrayNode failures = JsonValues.JSON.createArrayNode();
        for (int start = 0; start < documents.size(); start += batchSize) {
            int end = Math.min(start + batchSize, documents.size());
            List<BulkOperation> operations = new ArrayList<>();
            for (int i = start; i < end; i++) {
                JsonData document = JsonData.fromJson(documents.get(i).toString());
                String documentId = ids.get(i);
                operations.add(
                        action.equals("create")
                                ? BulkOperation.of(o -> o.create(op -> {
                                    op.index(index).document(document);
                                    return documentId == null ? op : op.id(documentId);
                                }))
                                : BulkOperation.of(o -> o.index(op -> {
                                    op.index(index).document(document);
                                    return documentId == null ? op : op.id(documentId);
                                })));
            }
            BulkRequest.Builder request = new BulkRequest.Builder().operations(operations);
            if (routing != null) {
                request.routing(routing);
            }
            if (end == documents.size()) {
                // one refresh after the last batch makes the whole bulk visible
                request.refresh(refreshEnum(refresh));
            }
            BulkRequest built = request.build();
            BulkResponse body;
            try {
                body = c.call("POST /_bulk", client -> client.bulk(built));
            } catch (ElasticsearchConnectorException e) {
                throw new ElasticsearchConnectorException(
                        e.getMessage() + " (before this failure " + indexed + " of " + documents.size()
                                + " documents were written; a bulk is not transactional)",
                        e.getStatus(),
                        e);
            }
            List<BulkResponseItem> items = body.items();
            if (items.size() != end - start) {
                throw new ElasticsearchConnectorException("Elasticsearch answered the bulk request with " + items.size()
                        + " item(s) for " + (end - start) + " document(s)");
            }
            for (int i = 0; i < items.size(); i++) {
                BulkResponseItem item = items.get(i);
                responseIds.add(item.id());
                int status = item.status();
                if (status / 100 == 2) {
                    indexed++;
                } else {
                    ObjectNode failure = failures.addObject();
                    failure.put("position", start + i);
                    failure.put("id", item.id());
                    failure.put("status", status);
                    failure.put(
                            "error",
                            (item.error() == null ? "error" : item.error().type()) + ": "
                                    + (item.error() == null || item.error().reason() == null
                                            ? ""
                                            : item.error().reason()));
                }
            }
            if (failOnError && !failures.isEmpty()) {
                notSent = documents.size() - end;
                break;
            }
        }
        if (!failures.isEmpty() && failOnError) {
            if (notSent > 0 && !"false".equals(refresh)) {
                // the refresh rides on the last batch, which was never sent: make what was written visible as asked
                try {
                    c.call(
                            "POST /" + index + "/_refresh",
                            client -> client.indices().refresh(r -> r.index(index)));
                } catch (ElasticsearchConnectorException e) {
                    throw new ElasticsearchConnectorException(
                            "The bulk stopped after a rejected batch (" + indexed + " written, " + notSent
                                    + " not sent) and the requested refresh failed: " + e.getMessage(),
                            e.getStatus(),
                            e);
                }
            }
            throw new ElasticsearchConnectorException(failures.size() + " document(s) were rejected by index '" + index
                    + "' (" + indexed + " written, " + notSent + " not sent because failOnError stops after the first "
                    + "batch with a rejection; a bulk is not transactional); first failure: " + failures.get(0));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(INDEXED, indexed);
        out.put(FAILED, (long) failures.size());
        out.put(FAILURES, JsonValues.toJava(failures));
        out.put(IDS, responseIds);
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private static void writeMetadata(Map<String, Object> out, Long version, Long seqNo, Long primaryTerm) {
        out.put(VERSION, version);
        out.put(SEQ_NO, seqNo);
        out.put(PRIMARY_TERM, primaryTerm);
    }

    /** The JSON of a client answer as a tree. */
    private static JsonNode tree(JsonData data) {
        try {
            return JsonValues.JSON.readTree(data.toJson().toString());
        } catch (JsonProcessingException e) {
            throw new ElasticsearchConnectorException("Elasticsearch answered with JSON that cannot be read: " + e, e);
        }
    }

    /** Builds a part of a request from an input; the client rejects what is not valid for its model. */
    private static <T> T requestPart(String input, Supplier<T> builder) {
        try {
            return builder.get();
        } catch (RuntimeException e) {
            throw new ElasticsearchConnectorException(
                    "Input '" + input + "' is not valid for Elasticsearch: " + e.getMessage(), e);
        }
    }

    private static Refresh refreshEnum(String refresh) {
        return switch (refresh) {
            case "true" -> Refresh.True;
            case "wait_for" -> Refresh.WaitFor;
            default -> Refresh.False;
        };
    }

    private static String index(ElasticsearchConnection c, Map<String, Object> in, boolean single) {
        String index = text(in.get(INDEX));
        if (index == null) {
            index = c.defaultIndex();
        }
        if (index == null) {
            throw new ElasticsearchConnectorException(
                    "No 'index' given and connection '" + c.name() + "' has no default-index");
        }
        index = index.trim();
        checkSegment(index);
        if (single && (index.contains(",") || index.contains("*"))) {
            throw new ElasticsearchConnectorException(
                    "'index' must name one index (an alias that points to one index also works), but is '" + index
                            + "'");
        }
        return index;
    }

    /** Whether a missing index is to be treated as an index without documents. */
    private static boolean ignoreUnavailable(Map<String, Object> in) {
        return bool(IGNORE_UNAVAILABLE, in.get(IGNORE_UNAVAILABLE), false);
    }

    private static String required(Map<String, Object> in, String name) {
        String value = text(in.get(name));
        if (value == null) {
            throw new ElasticsearchConnectorException("Input '" + name + "' is required");
        }
        return value;
    }

    private static String refresh(ElasticsearchConnection c, Map<String, Object> in) {
        Object value = in.get(REFRESH);
        if (value == null) {
            return c.refresh();
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (!Set.of("true", "false", "wait_for").contains(text)) {
            throw new ElasticsearchConnectorException(
                    "'refresh' must be true, false or wait_for, but is '" + value + "'");
        }
        return text;
    }

    private static List<String> names(String what, Object value) {
        return ElasticsearchParameters.names(what, value);
    }

    private static boolean resultAsJson(Map<String, Object> in) {
        Object value = in.get(RESULT_AS);
        if (value == null) {
            return false;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (text.equals("json")) {
            return true;
        }
        if (text.equals("map")) {
            return false;
        }
        throw new ElasticsearchConnectorException("'resultAs' must be map or json, but is '" + value + "'");
    }

    private static Object mapped(JsonNode node, boolean json) {
        return json ? SpinJson.parse(node.toString()) : JsonValues.toJava(node);
    }

    /** Rejects a dot segment: any proxy or gateway in front of the cluster resolves it ("DELETE /idx/_doc/.." becomes "DELETE /idx/"). */
    private static void checkSegment(String segment) {
        for (String part : segment.split("[,/]", -1)) {
            if (part.equals(".") || part.equals("..")) {
                throw new ElasticsearchConnectorException(
                        "An id or index name must not be '.' or '..' (it would change the request path)");
            }
        }
    }

    /** The longest document id Elasticsearch accepts, in UTF-8 bytes (mapping reference, {@code _id} field). */
    static final int MAX_ID_BYTES = 512;

    /**
     * A document id is one path segment; a comma is part of it, only the whole segment {@code .}/{@code ..} is refused.
     * An id longer than {@value #MAX_ID_BYTES} bytes can never exist, so it is refused before any request: otherwise a
     * get with {@code allowMissing} or a delete would echo it back as an output text longer than the engine may be
     * able to store in a String variable.
     */
    private static String checkedId(String id) {
        if (id.equals(".") || id.equals("..")) {
            throw new ElasticsearchConnectorException(
                    "An id or index name must not be '.' or '..' (it would change the request path)");
        }
        int bytes = id.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_ID_BYTES) {
            throw new ElasticsearchConnectorException(
                    "An id must not be longer than " + MAX_ID_BYTES + " bytes (UTF-8), but has " + bytes + " bytes");
        }
        return id;
    }

    /**
     * A document id that goes into the request path: {@link #checkedId} plus {@link #checkIdSegments}. A bulk
     * {@code idField} value goes into the request body and only takes {@link #checkedId}.
     */
    private static String checkedPathId(String id) {
        checkIdSegments(id);
        return checkedId(id);
    }

    /**
     * Defence in depth for a document id that a proxy in front of the cluster may decode ({@code %2F} to {@code /}):
     * refuses a {@code .} or {@code ..} part between {@code /}, the only way out of the {@code /<index>/_doc/} prefix.
     * Every other id stays legal (a {@code /}, a part starting with {@code _}, control characters: the id is
     * percent-encoded as one segment). The message never echoes the id.
     */
    static void checkIdSegments(String id) {
        for (String segment : id.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new ElasticsearchConnectorException(
                        "An id must not contain a '.' or '..' segment between '/' (it would change the request path)");
            }
        }
    }

    /** Path segment encoding; a comma stays one so that {@code a,b} still names two indices. */
    static String encode(String segment) {
        checkSegment(segment);
        return URLEncoder.encode(segment, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("%2C", ",");
    }

    /** Query parameters of a request under construction; parameters without a value are left out. */
    private static final class Params {
        private final Map<String, String> values = new LinkedHashMap<>();

        Params add(String name, String value) {
            if (value != null && !value.isEmpty()) {
                values.put(name, value);
            }
            return this;
        }

        Map<String, String> map() {
            return Map.copyOf(values);
        }
    }
}
