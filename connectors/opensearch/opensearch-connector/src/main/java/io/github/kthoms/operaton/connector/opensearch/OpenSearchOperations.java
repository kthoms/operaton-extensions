/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import static io.github.kthoms.operaton.connector.opensearch.OpenSearchParameters.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.opensearch.internal.JsonValues;
import io.github.kthoms.operaton.connector.opensearch.internal.RestClient;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Runs the operations of the connector against OpenSearch: validates the inputs, builds the request, calls the REST
 * API and maps the answer to output parameters. Stateless apart from the registry; thread-safe.
 *
 * <p>Writes are not part of the engine transaction. Index and delete by id, update with a document and the bulk
 * {@code index} action can be repeated with the same inputs; see the README, "Retry safety".
 */
public final class OpenSearchOperations {

    private static final JsonNode MATCH_ALL =
            JsonValues.JSON.createObjectNode().set("match_all", JsonValues.JSON.createObjectNode());
    private static final int MAX_BATCH_SIZE = 10_000;

    private final OpenSearchClientRegistry registry;

    public OpenSearchOperations(OpenSearchClientRegistry registry) {
        this.registry = registry;
    }

    /**
     * Runs one operation.
     *
     * @param inputs the connector inputs (see {@link OpenSearchOperation#inputs()})
     * @return the output parameters, always with every name of {@link OpenSearchOperation#outputs()}
     * @throws OpenSearchConnectorException when an input is invalid or OpenSearch fails the request
     */
    public Map<String, Object> execute(OpenSearchOperation operation, Map<String, Object> inputs) {
        try {
            for (String name : inputs.keySet()) {
                if (isKnownInput(name) && !operation.reads(name)) {
                    throw new OpenSearchConnectorException("Input '" + name + "' is not read by this operation");
                }
            }
            Map<String, Object> placeholders = placeholderValues(inputs);
            rejectUnreferencedInputs(inputs);
            OpenSearchConnection connection = registry.connection(text(inputs.get(CONNECTION)));
            return switch (operation) {
                case INDEX -> index(connection, inputs, placeholders);
                case GET -> get(connection, inputs);
                case UPDATE -> update(connection, inputs, placeholders);
                case DELETE -> delete(connection, inputs, placeholders);
                case SEARCH -> search(connection, inputs, placeholders);
                case BULK -> bulk(connection, inputs, placeholders);
            };
        } catch (OpenSearchConnectorException e) {
            throw new OpenSearchConnectorException(operation.connectorId() + ": " + e.getMessage(), e.getStatus(), e);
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
                throw new OpenSearchConnectorException("Input '" + name + "' is not an input of this connector and no "
                        + "{\"$param\": \"" + name + "\"} refers to it (misspelt input name?)");
            }
        }
    }

    // ------------------------------------------------------------------ index

    private Map<String, Object> index(OpenSearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, true);
        ObjectNode document = JsonValues.toObject(DOCUMENT, in.get(DOCUMENT), ph);
        if (document == null) {
            throw new OpenSearchConnectorException("Input 'document' is required");
        }
        String rawId = text(in.get(ID));
        String id = rawId == null ? null : checkedId(rawId);
        boolean createOnly = bool(CREATE_ONLY, in.get(CREATE_ONLY), false);
        if (createOnly && id == null) {
            throw new OpenSearchConnectorException("'createOnly' needs an 'id' (without one, every document is new)");
        }
        Query q = new Query().add("refresh", refresh(c, in)).add("routing", text(in.get(ROUTING)));
        if (createOnly) {
            q.add("op_type", "create");
        }
        String path = "/" + encode(index) + "/_doc" + (id == null ? "" : "/" + encodeId(id)) + q;
        JsonNode body = call(c, id == null ? "POST" : "PUT", path, document.toString(), "application/json", Set.of())
                .body();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ID, body.path("_id").asText(null));
        out.put(INDEX, body.path("_index").asText(null));
        out.put(RESULT, body.path("result").asText(null));
        writeMetadata(out, body);
        return out;
    }

    // ------------------------------------------------------------------ get

    private Map<String, Object> get(OpenSearchConnection c, Map<String, Object> in) {
        String index = index(c, in, true);
        String id = checkedId(required(in, ID));
        boolean allowMissing = bool(ALLOW_MISSING, in.get(ALLOW_MISSING), false);
        boolean json = resultAsJson(in);
        Query q = new Query()
                .add("routing", text(in.get(ROUTING)))
                .add("_source_includes", joined(names(SOURCE_INCLUDES, in.get(SOURCE_INCLUDES))))
                .add("_source_excludes", joined(names(SOURCE_EXCLUDES, in.get(SOURCE_EXCLUDES))));
        RestClient.Response response =
                call(c, "GET", "/" + encode(index) + "/_doc/" + encodeId(id) + q, null, null, Set.of(404));
        if (!response.body().path("found").isBoolean()) {
            throw new OpenSearchConnectorException("OpenSearch answered the get of '" + id + "' in index '" + index
                    + "' with HTTP " + response.status() + " and no 'found' flag; not an OpenSearch document answer");
        }
        boolean found = response.body().path("found").asBoolean();
        if (!found && !allowMissing) {
            throw new OpenSearchConnectorException(
                    "Document '" + id + "' not found in index '" + index
                            + "' (set allowMissing to treat that as a result)",
                    404,
                    null);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(FOUND, found);
        out.put(RESULT, found ? mapped(response.body().path("_source"), json) : null);
        out.put(ID, id);
        writeMetadata(out, found ? response.body() : null);
        return out;
    }

    // ------------------------------------------------------------------ update

    private Map<String, Object> update(OpenSearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, true);
        String id = checkedId(required(in, ID));
        ObjectNode document = JsonValues.toObject(DOCUMENT, in.get(DOCUMENT), ph);
        ObjectNode script = JsonValues.toObject(SCRIPT, in.get(SCRIPT), ph);
        ObjectNode upsert = JsonValues.toObject(UPSERT, in.get(UPSERT), ph);
        boolean docAsUpsert = bool(DOC_AS_UPSERT, in.get(DOC_AS_UPSERT), false);
        if ((document == null) == (script == null)) {
            throw new OpenSearchConnectorException(
                    "Give exactly one of 'document' (a partial document to merge) and 'script'");
        }
        if (docAsUpsert && (document == null || upsert != null)) {
            throw new OpenSearchConnectorException(
                    "'docAsUpsert' needs a 'document' and cannot be combined with 'upsert'");
        }
        ObjectNode body = JsonValues.JSON.createObjectNode();
        if (document != null) {
            body.set("doc", document);
        } else {
            body.set("script", script);
        }
        if (upsert != null) {
            body.set("upsert", upsert);
        }
        if (docAsUpsert) {
            body.put("doc_as_upsert", true);
        }
        Integer retries = integer(RETRY_ON_CONFLICT, in.get(RETRY_ON_CONFLICT));
        Query q = new Query()
                .add("refresh", refresh(c, in))
                .add("routing", text(in.get(ROUTING)))
                .add("retry_on_conflict", retries == null ? null : retries.toString());
        JsonNode answer = call(
                        c,
                        "POST",
                        "/" + encode(index) + "/_update/" + encodeId(id) + q,
                        body.toString(),
                        "application/json",
                        Set.of())
                .body();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(ID, answer.path("_id").asText(null));
        out.put(RESULT, answer.path("result").asText(null));
        writeMetadata(out, answer);
        return out;
    }

    // ------------------------------------------------------------------ delete

    private Map<String, Object> delete(OpenSearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String rawId = text(in.get(ID));
        String id = rawId == null ? null : checkedId(rawId);
        ObjectNode query = JsonValues.toObject(QUERY, in.get(QUERY), ph);
        if ((id == null) == (query == null)) {
            throw new OpenSearchConnectorException(
                    "Give exactly one of 'id' (delete one document) and 'query' (delete every match; "
                            + "{\"match_all\": {}} must be written out)");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (id != null) {
            if (in.get(PROCEED_ON_CONFLICTS) != null || in.get(IGNORE_UNAVAILABLE) != null) {
                throw new OpenSearchConnectorException(
                        "'proceedOnConflicts' and 'ignoreUnavailable' only apply to delete by 'query'");
            }
            String index = index(c, in, true);
            Query q = new Query().add("refresh", refresh(c, in)).add("routing", text(in.get(ROUTING)));
            JsonNode body = call(
                            c, "DELETE", "/" + encode(index) + "/_doc/" + encodeId(id) + q, null, null, Set.of(404))
                    .body();
            if (!body.path("result").isTextual()) {
                throw new OpenSearchConnectorException("OpenSearch answered the delete of '" + id + "' in index '"
                        + index + "' with no 'result'; not an OpenSearch delete answer");
            }
            String result = body.path("result").asText();
            out.put(RESULT, result);
            out.put(DELETED, "deleted".equals(result) ? 1L : 0L);
            out.put(TOTAL, null);
            out.put(VERSION_CONFLICTS, null);
            return out;
        }
        String index = index(c, in, false);
        boolean proceed = bool(PROCEED_ON_CONFLICTS, in.get(PROCEED_ON_CONFLICTS), false);
        // _delete_by_query only knows a boolean refresh; wait_for is the stronger of the two, so true honours it
        String refresh = "false".equals(refresh(c, in)) ? "false" : "true";
        Query q = new Query()
                .add("refresh", refresh)
                .add("conflicts", proceed ? "proceed" : "abort")
                .add("ignore_unavailable", ignoreUnavailable(in))
                .add("routing", text(in.get(ROUTING)));
        ObjectNode request = JsonValues.JSON.createObjectNode();
        request.set("query", query);
        JsonNode body = call(
                        c,
                        "POST",
                        "/" + encode(index) + "/_delete_by_query" + q,
                        request.toString(),
                        "application/json",
                        Set.of())
                .body();
        JsonNode failures = body.path("failures");
        if (failures.isArray() && !failures.isEmpty()) {
            throw new OpenSearchConnectorException(failures.size() + " delete failure(s) in index '" + index
                    + "' (deleted so far: " + body.path("deleted").asLong() + "); first: "
                    + failures.get(0).toString());
        }
        if (body.path("timed_out").asBoolean(false)) {
            throw new OpenSearchConnectorException("The delete by query on index '" + index + "' timed out after "
                    + body.path("deleted").asLong() + " deletion(s)");
        }
        long deleted = body.path("deleted").asLong();
        out.put(RESULT, deleted > 0 ? "deleted" : "not_found");
        out.put(DELETED, deleted);
        out.put(TOTAL, body.path("total").asLong());
        out.put(VERSION_CONFLICTS, body.path("version_conflicts").asLong());
        return out;
    }

    // ------------------------------------------------------------------ search

    private Map<String, Object> search(OpenSearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, false);
        ResultFormat format =
                in.get(RESULT_FORMAT) == null ? ResultFormat.DOCUMENTS : ResultFormat.parse(in.get(RESULT_FORMAT));
        boolean json = resultAsJson(in);
        boolean includeId = bool(INCLUDE_ID, in.get(INCLUDE_ID), false);
        boolean allowEmpty = bool(ALLOW_EMPTY, in.get(ALLOW_EMPTY), false);
        if (allowEmpty && format != ResultFormat.SINGLE_DOCUMENT) {
            throw new OpenSearchConnectorException("'allowEmpty' only applies to resultFormat SINGLE_DOCUMENT");
        }
        Integer requested = integer(SIZE, in.get(SIZE));
        if (requested != null && requested < 1 && format == ResultFormat.SINGLE_DOCUMENT) {
            throw new OpenSearchConnectorException("'size' must be at least 1 for resultFormat SINGLE_DOCUMENT");
        }
        int size = requested != null ? requested : format == ResultFormat.SINGLE_DOCUMENT ? 2 : c.defaultSize();
        if (size > c.maxSize()) {
            throw new OpenSearchConnectorException("'size' " + size + " exceeds the maximum of " + c.maxSize()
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
        Query q = new Query()
                .add("allow_partial_search_results", "false")
                .add("ignore_unavailable", ignoreUnavailable(in))
                .add("routing", text(in.get(ROUTING)));
        JsonNode body = call(
                        c,
                        "POST",
                        "/" + encode(index) + "/_search" + q,
                        request.toString(),
                        "application/json",
                        Set.of())
                .body();
        if (body.path("timed_out").asBoolean(false)) {
            throw new OpenSearchConnectorException(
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
                    throw new OpenSearchConnectorException("resultFormat SINGLE_DOCUMENT, but the query matches "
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
                        throw new OpenSearchConnectorException(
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
        throw new OpenSearchConnectorException("'sort' must be a JSON array, a sort object or a field name");
    }

    // ------------------------------------------------------------------ bulk

    private Map<String, Object> bulk(OpenSearchConnection c, Map<String, Object> in, Map<String, Object> ph) {
        String index = index(c, in, true);
        ArrayNode documents = JsonValues.toArray(DOCUMENTS, in.get(DOCUMENTS), ph);
        if (documents == null || documents.isEmpty()) {
            throw new OpenSearchConnectorException("Input 'documents' is required and must not be empty");
        }
        String action = text(in.get(ACTION)) == null
                ? "index"
                : text(in.get(ACTION)).trim().toLowerCase(Locale.ROOT);
        if (!action.equals("index") && !action.equals("create")) {
            throw new OpenSearchConnectorException("Unknown action '" + in.get(ACTION) + "'; supported: index, create");
        }
        String idField = text(in.get(ID_FIELD));
        Integer batchSizeInput = integer(BATCH_SIZE, in.get(BATCH_SIZE));
        int batchSize = batchSizeInput == null ? 500 : batchSizeInput;
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new OpenSearchConnectorException(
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
                throw new OpenSearchConnectorException(
                        "'documents'[" + i + "] must be a JSON object, but is " + document.getNodeType());
            }
            if (idField == null) {
                ids.add(null);
            } else {
                JsonNode id = document.get(idField);
                if (id == null || !id.isValueNode() || id.isNull()) {
                    throw new OpenSearchConnectorException(
                            "'documents'[" + i + "] has no scalar field '" + idField + "' to use as its id");
                }
                try {
                    ids.add(checkedId(id.asText()));
                } catch (OpenSearchConnectorException e) {
                    throw new OpenSearchConnectorException("'documents'[" + i + "]: " + e.getMessage(), e);
                }
            }
        }

        long indexed = 0;
        int notSent = 0;
        List<Object> responseIds = new ArrayList<>();
        ArrayNode failures = JsonValues.JSON.createArrayNode();
        for (int start = 0; start < documents.size(); start += batchSize) {
            int end = Math.min(start + batchSize, documents.size());
            StringBuilder ndjson = new StringBuilder();
            for (int i = start; i < end; i++) {
                ObjectNode meta = JsonValues.JSON.createObjectNode();
                meta.put("_index", index);
                if (ids.get(i) != null) {
                    meta.put("_id", ids.get(i));
                }
                ObjectNode line = JsonValues.JSON.createObjectNode();
                line.set(action, meta);
                ndjson.append(line.toString()).append('\n');
                ndjson.append(documents.get(i).toString()).append('\n');
            }
            Query q = new Query().add("routing", routing);
            if (end == documents.size()) {
                // one refresh after the last batch makes the whole bulk visible
                q.add("refresh", refresh);
            }
            JsonNode body;
            try {
                body = call(c, "POST", "/_bulk" + q, ndjson.toString(), "application/x-ndjson", Set.of())
                        .body();
            } catch (OpenSearchConnectorException e) {
                throw new OpenSearchConnectorException(
                        e.getMessage() + " (before this failure " + indexed + " of " + documents.size()
                                + " documents were written; a bulk is not transactional)",
                        e.getStatus(),
                        e);
            }
            JsonNode items = body.path("items");
            if (!items.isArray() || items.size() != end - start) {
                throw new OpenSearchConnectorException("OpenSearch answered the bulk request with "
                        + (items.isArray() ? items.size() : "no") + " item(s) for " + (end - start) + " document(s)");
            }
            for (int i = 0; i < items.size(); i++) {
                JsonNode item = items.get(i).elements().next();
                responseIds.add(item.path("_id").asText(null));
                int status = item.path("status").asInt();
                if (status / 100 == 2) {
                    indexed++;
                } else {
                    ObjectNode failure = failures.addObject();
                    failure.put("position", start + i);
                    failure.set("id", item.path("_id"));
                    failure.put("status", status);
                    failure.put(
                            "error",
                            item.path("error").path("type").asText("error") + ": "
                                    + item.path("error").path("reason").asText(""));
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
                    call(c, "POST", "/" + encode(index) + "/_refresh", null, null, Set.of());
                } catch (OpenSearchConnectorException e) {
                    throw new OpenSearchConnectorException(
                            "The bulk stopped after a rejected batch (" + indexed + " written, " + notSent
                                    + " not sent) and the requested refresh failed: " + e.getMessage(),
                            e.getStatus(),
                            e);
                }
            }
            throw new OpenSearchConnectorException(failures.size() + " document(s) were rejected by index '" + index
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

    private RestClient.Response call(
            OpenSearchConnection c,
            String method,
            String path,
            String body,
            String contentType,
            Set<Integer> accepted) {
        return c.rest().execute(method, path, body, contentType, accepted);
    }

    private static void writeMetadata(Map<String, Object> out, JsonNode body) {
        out.put(
                VERSION,
                body == null || !body.has("_version")
                        ? null
                        : body.get("_version").asLong());
        out.put(
                SEQ_NO,
                body == null || !body.has("_seq_no")
                        ? null
                        : body.get("_seq_no").asLong());
        out.put(
                PRIMARY_TERM,
                body == null || !body.has("_primary_term")
                        ? null
                        : body.get("_primary_term").asLong());
    }

    private static String index(OpenSearchConnection c, Map<String, Object> in, boolean single) {
        String index = text(in.get(INDEX));
        if (index == null) {
            index = c.defaultIndex();
        }
        if (index == null) {
            throw new OpenSearchConnectorException(
                    "No 'index' given and connection '" + c.name() + "' has no default-index");
        }
        index = index.trim();
        checkSegment(index);
        if (single && (index.contains(",") || index.contains("*"))) {
            throw new OpenSearchConnectorException(
                    "'index' must name one index (an alias that points to one index also works), but is '" + index
                            + "'");
        }
        return index;
    }

    /** {@code "true"} when a missing index is to be treated as an index without documents, otherwise null. */
    private static String ignoreUnavailable(Map<String, Object> in) {
        return bool(IGNORE_UNAVAILABLE, in.get(IGNORE_UNAVAILABLE), false) ? "true" : null;
    }

    private static String required(Map<String, Object> in, String name) {
        String value = text(in.get(name));
        if (value == null) {
            throw new OpenSearchConnectorException("Input '" + name + "' is required");
        }
        return value;
    }

    private static String refresh(OpenSearchConnection c, Map<String, Object> in) {
        Object value = in.get(REFRESH);
        if (value == null) {
            return c.refresh();
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (!Set.of("true", "false", "wait_for").contains(text)) {
            throw new OpenSearchConnectorException("'refresh' must be true, false or wait_for, but is '" + value + "'");
        }
        return text;
    }

    private static List<String> names(String what, Object value) {
        return OpenSearchParameters.names(what, value);
    }

    private static String joined(List<String> names) {
        return names == null ? null : String.join(",", names);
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
        throw new OpenSearchConnectorException("'resultAs' must be map or json, but is '" + value + "'");
    }

    private static Object mapped(JsonNode node, boolean json) {
        return json ? SpinJson.parse(node.toString()) : JsonValues.toJava(node);
    }

    /** Rejects a dot segment: any proxy or gateway in front of the cluster resolves it ("DELETE /idx/_doc/.." becomes "DELETE /idx/"). */
    private static void checkSegment(String segment) {
        for (String part : segment.split(",", -1)) {
            if (part.equals(".") || part.equals("..")) {
                throw new OpenSearchConnectorException(
                        "An id or index name must not be '.' or '..' (it would change the request path)");
            }
        }
    }

    /** The longest document id OpenSearch accepts, in UTF-8 bytes (the {@code _id} field limit). */
    static final int MAX_ID_BYTES = 512;

    /**
     * An id longer than {@value #MAX_ID_BYTES} bytes can never exist, so it is refused before any request: otherwise a
     * get with {@code allowMissing} or a delete would echo it back as an output text longer than the engine may be
     * able to store in a String variable.
     */
    private static String checkedId(String id) {
        checkIdSegments(id);
        int bytes = id.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_ID_BYTES) {
            throw new OpenSearchConnectorException(
                    "An id must not be longer than " + MAX_ID_BYTES + " bytes (UTF-8), but has " + bytes + " bytes");
        }
        return id;
    }

    /**
     * Defence in depth for a document id that a proxy in front of the cluster may decode ({@code %2F} to {@code /}):
     * refuses a {@code .} or {@code ..} segment between {@code /}, a segment starting with {@code _} after a
     * {@code /} (an API endpoint such as {@code _bulk}) and control characters. The message never echoes the id.
     */
    static void checkIdSegments(String id) {
        for (String segment : id.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new OpenSearchConnectorException(
                        "An id must not contain a '.' or '..' segment between '/' (it would change the request path)");
            }
        }
        String[] segments = id.split("/", -1);
        for (int i = 1; i < segments.length; i++) {
            if (segments[i].startsWith("_")) {
                throw new OpenSearchConnectorException(
                        "An id must not contain a segment starting with '_' after a '/' (it could name an API endpoint)");
            }
        }
        if (id.codePoints().anyMatch(Character::isISOControl)) {
            throw new OpenSearchConnectorException("An id must not contain control characters");
        }
    }

    /** Path segment encoding of a document id: a comma is part of the id, only the whole segment {@code .}/{@code ..} is refused. */
    static String encodeId(String id) {
        checkIdSegments(id);
        return URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** Path segment encoding; a comma stays one so that {@code a,b} still names two indices. */
    static String encode(String segment) {
        checkSegment(segment);
        return URLEncoder.encode(segment, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("%2C", ",");
    }

    /** A query string under construction; parameters without a value are left out. */
    private static final class Query {
        private final StringBuilder text = new StringBuilder();

        Query add(String name, String value) {
            if (value != null && !value.isEmpty()) {
                text.append(text.length() == 0 ? '?' : '&')
                        .append(name)
                        .append('=')
                        .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
            }
            return this;
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }
}
