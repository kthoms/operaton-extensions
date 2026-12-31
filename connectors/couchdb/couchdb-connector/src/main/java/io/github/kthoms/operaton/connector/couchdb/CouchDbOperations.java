/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ALLOW_EMPTY;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ALLOW_MISSING;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.ALLOW_OPERATORS_IN_VALUES;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.CONFLICTS;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.CONFLICT_ERROR_CODE;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.CONNECTION;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.COUNT;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.DATABASE;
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
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.VIEW;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.WARNING;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.WRITTEN;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.bool;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.integer;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.isKnownInput;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.names;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.optionalBool;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.placeholderValues;
import static io.github.kthoms.operaton.connector.couchdb.CouchDbParameters.text;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.kthoms.operaton.connector.couchdb.internal.JsonValues;
import io.github.kthoms.operaton.connector.couchdb.internal.LongText;
import io.github.kthoms.operaton.connector.couchdb.internal.RestClient;
import io.github.kthoms.operaton.connector.couchdb.internal.ServerText;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the operations of the connector against CouchDB: validates the inputs, builds the request, calls the HTTP API
 * and maps the answer to output parameters. Stateless apart from the registry; thread-safe.
 *
 * <p>Writes are not part of the engine transaction. A write with a revision is CouchDB's optimistic concurrency: when
 * the document has changed since that revision was read, CouchDB answers 409 and the call fails, or throws a
 * {@link BpmnError} with the call's {@code conflictErrorCode}. See the README, "Write semantics".
 */
public final class CouchDbOperations {

    private static final Logger LOG = LoggerFactory.getLogger(CouchDbOperations.class);

    /** The most documents one {@code couchdb-bulk} call may send. */
    static final int MAX_BULK_DOCUMENTS = 10_000;

    /** The inputs holding JSON, in which {@code $param} placeholders may appear. */
    private static final List<String> JSON_INPUTS =
            List.of(DOCUMENT, DOCUMENTS, SELECTOR, SORT, KEY, KEYS, START_KEY, END_KEY);

    private final CouchDbClientRegistry registry;

    public CouchDbOperations(CouchDbClientRegistry registry) {
        this.registry = registry;
    }

    /**
     * Runs one operation.
     *
     * @param inputs the connector inputs (see {@link CouchDbOperation#inputs()})
     * @return the output parameters, always with every name of {@link CouchDbOperation#outputs()}
     * @throws CouchDbConnectorException when an input is invalid or CouchDB fails the request
     * @throws BpmnError on a revision conflict of {@code couchdb-put} or {@code couchdb-delete} when the call sets
     *     {@code conflictErrorCode}
     */
    public Map<String, Object> execute(CouchDbOperation operation, Map<String, Object> inputs) {
        String connectionName = text(inputs.get(CONNECTION));
        try {
            for (String name : inputs.keySet()) {
                if (isKnownInput(name) && !operation.reads(name)) {
                    throw new CouchDbConnectorException("Input '" + name + "' is not read by this operation");
                }
            }
            Map<String, Object> placeholders = placeholderValues(inputs);
            if (!bool(ALLOW_OPERATORS_IN_VALUES, inputs.get(ALLOW_OPERATORS_IN_VALUES), false)) {
                rejectOperatorsInValues(placeholders);
            }
            rejectUnreferencedInputs(inputs);
            CouchDbConnection connection = registry.connection(connectionName);
            connectionName = connection.name();
            String database = database(connection, inputs);
            boolean inEngine = CouchDbConnectors.currentConfiguration() != null;
            if (inEngine) {
                checkTextOutputsFit(operation, connection);
            }
            Map<String, Object> outputs = switch (operation) {
                case GET -> get(connection, database, inputs);
                case PUT -> put(connection, database, inputs, placeholders);
                case DELETE -> delete(connection, database, inputs);
                case BULK -> bulk(connection, database, inputs, placeholders);
                case FIND -> find(connection, database, inputs, placeholders);
                case VIEW -> view(connection, database, inputs, placeholders);
            };
            return inEngine ? storable(operation, outputs, connection) : outputs;
        } catch (CouchDbConnectorException e) {
            throw new CouchDbConnectorException(
                    operation.connectorId() + (connectionName == null ? "" : " on connection '" + connectionName + "'")
                            + ": " + e.getMessage(),
                    e.getStatus(),
                    e);
        }
    }

    /**
     * A placeholder value that is a map, a list or a Spin JSON value is inserted as structure. A key starting with
     * {@code $} inside it is a Mango operator ({@code {"$ne": null}}, {@code {"$regex": ".*"}}) that would widen a
     * selector to documents the model never meant to reach, so it is refused unless the call sets
     * {@code allowOperatorsInValues}. Text values are always JSON strings and need no check.
     */
    private static void rejectOperatorsInValues(Map<String, Object> placeholders) {
        for (Map.Entry<String, Object> entry : placeholders.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence) {
                continue;
            }
            JsonNode node = JsonValues.toNode("parameter '" + entry.getKey() + "'", value);
            String key = node == null ? null : operatorKey(node);
            if (key != null) {
                throw new CouchDbConnectorException("Placeholder value '" + entry.getKey() + "' contains the key '"
                        + ServerText.shorten(key, 64) + "': a key starting with '$' is a query operator and is not"
                        + " allowed inside a value; set allowOperatorsInValues to true if the value is trusted");
            }
        }
    }

    /** The first object key starting with {@code $} anywhere in {@code node}, or null. */
    private static String operatorKey(JsonNode node) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (field.getKey().startsWith("$")) {
                    return field.getKey();
                }
                String inner = operatorKey(field.getValue());
                if (inner != null) {
                    return inner;
                }
            }
        } else if (node.isArray()) {
            for (JsonNode element : node) {
                String inner = operatorKey(element);
                if (inner != null) {
                    return inner;
                }
            }
        }
        return null;
    }

    /**
     * The string-variable-limit (CFG-9), checked before the call. A connector's outputs reach process variables
     * through output mappings ({@code ${id}}), which hand the engine the plain text: a JSON object value would arrive
     * as a string again, so a text longer than the engine's text column cannot be stored and would fail at flush time
     * with a database error, after the write. So a write whose {@code id} or {@code rev} output may not fit is refused
     * before anything is sent. Maps, lists and Spin values are stored as objects and have no such limit.
     */
    private static void checkTextOutputsFit(CouchDbOperation operation, CouchDbConnection connection) {
        if (!operation.outputs().contains(REV)) {
            return;
        }
        int limit = connection.stringVariableLimit();
        if (!LongText.fits(CouchDbNames.MAX_REVISION_CHARS, limit)) {
            throw new CouchDbConnectorException("string-variable-limit " + limit + " of connection '"
                    + connection.name() + "' is too small for the output 'rev' (a CouchDB revision has up to "
                    + CouchDbNames.MAX_REVISION_CHARS + " characters); raise string-variable-limit");
        }
    }

    /**
     * Refuses, before a write inside an engine command, a document id whose {@code id} output would not fit the
     * string-variable-limit (see {@link #checkTextOutputsFit}).
     */
    private static void checkIdFits(CouchDbConnection connection, String id) {
        int limit = connection.stringVariableLimit();
        if (id != null && !LongText.fits(id.length(), limit) && CouchDbConnectors.currentConfiguration() != null) {
            throw new CouchDbConnectorException("The document id has " + id.length() + " characters, more than the"
                    + " string-variable-limit (" + limit + ") of connection '" + connection.name() + "'; the output"
                    + " 'id' could not be stored as a process variable. Use a shorter id or raise"
                    + " string-variable-limit (at most " + CouchDbConnectionProperties.MAX_STRING_VARIABLE_LIMIT + ")");
        }
    }

    /**
     * After the call, a text output longer than the string-variable-limit (only an id CouchDB generated, or the id of
     * a read, can get here): a write is confirmed, so the output is logged and left unset (ERR-9); a
     * read changed nothing, so it fails.
     */
    private static Map<String, Object> storable(
            CouchDbOperation operation, Map<String, Object> outputs, CouchDbConnection connection) {
        int limit = connection.stringVariableLimit();
        boolean write = operation == CouchDbOperation.PUT || operation == CouchDbOperation.DELETE;
        for (Map.Entry<String, Object> entry : outputs.entrySet()) {
            if (entry.getValue() instanceof String text && !LongText.fits(text.length(), limit)) {
                if (!write) {
                    throw new CouchDbConnectorException("The output '" + entry.getKey() + "' has " + text.length()
                            + " characters, more than the string-variable-limit (" + limit + ") of connection '"
                            + connection.name() + "'; raise string-variable-limit");
                }
                LOG.warn(
                        "{} on connection '{}': CouchDB confirmed the write, but the output '{}' has {} characters,"
                                + " more than the string-variable-limit ({}); it is left unset",
                        operation.connectorId(),
                        connection.name(),
                        entry.getKey(),
                        text.length(),
                        limit);
                entry.setValue(null);
            }
        }
        return outputs;
    }

    /**
     * An input that no operation reads is a placeholder value, so it must be named by a {@code $param} of this call;
     * otherwise it is a misspelt input ({@code allowmissing}, {@code limt}) that would silently lose its effect.
     * Entries of the {@code parameters} map are placeholder values by definition and need not be referenced.
     */
    private static void rejectUnreferencedInputs(Map<String, Object> inputs) {
        Set<String> referenced = new HashSet<>();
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
                throw new CouchDbConnectorException("Input '" + name + "' is not an input of this connector and no "
                        + "{\"$param\": \"" + name + "\"} refers to it (misspelt input name?)");
            }
        }
    }

    // ------------------------------------------------------------------ get

    private Map<String, Object> get(CouchDbConnection c, String database, Map<String, Object> in) {
        String id = CouchDbNames.documentId(ID, required(in, ID));
        String rev = optionalRevision(in);
        boolean allowMissing = bool(ALLOW_MISSING, in.get(ALLOW_MISSING), false);
        boolean json = resultAsJson(in);
        String path = docPath(database, id) + new Query().add("rev", rev);
        RestClient.Response response = c.rest().execute("GET", path, null, Set.of(404));
        Map<String, Object> out = new LinkedHashMap<>();
        if (response.status() == 404) {
            missingDocument(response, id, database, rev, allowMissing);
            out.put(FOUND, false);
            out.put(RESULT, null);
            out.put(ID, id);
            out.put(REV, null);
            return out;
        }
        JsonNode body = response.body();
        if (!body.isObject() || !body.path("_rev").isTextual()) {
            throw new CouchDbConnectorException("CouchDB answered the get of '" + id + "' in database '" + database
                    + "' without a document revision; not a CouchDB document answer");
        }
        out.put(FOUND, true);
        out.put(RESULT, mapped(body, json));
        out.put(ID, id);
        out.put(
                REV,
                CouchDbNames.revision("_rev of the answer", body.get("_rev").asText()));
        return out;
    }

    /**
     * Classifies a 404: a missing database always fails; a missing or deleted document fails unless allowed.
     */
    private static void missingDocument(
            RestClient.Response response, String id, String database, String rev, boolean allowMissing) {
        String reason = ServerText.shorten(response.body().path("reason").asText(""));
        if (!"not_found".equals(response.body().path("error").asText())
                || !(reason.equals("missing") || reason.equals("deleted"))) {
            throw new CouchDbConnectorException(
                    "CouchDB answered HTTP 404 for document '" + id + "' in database '" + database + "': "
                            + ServerText.shorten(response.body().path("error").asText("not_found"))
                            + (reason.isEmpty() ? "" : ": " + reason)
                            + (reason.startsWith("Database does not exist") ? " (create the database first)" : ""),
                    404,
                    null);
        }
        if (!allowMissing) {
            throw new CouchDbConnectorException(
                    "Document '" + id + "'" + (rev == null ? "" : " in revision " + rev) + " not found in database '"
                            + database + "' (" + reason + "; set allowMissing to treat that as a result)",
                    404,
                    null);
        }
    }

    // ------------------------------------------------------------------ put

    private Map<String, Object> put(
            CouchDbConnection c, String database, Map<String, Object> in, Map<String, Object> ph) {
        ObjectNode document = JsonValues.toObject(DOCUMENT, in.get(DOCUMENT), ph);
        if (document == null) {
            throw new CouchDbConnectorException("Input 'document' is required");
        }
        if (document.has("_deleted")) {
            throw new CouchDbConnectorException(
                    "The document must not contain '_deleted'; use couchdb-delete to delete a document");
        }
        String inputId = text(in.get(ID)) == null ? null : CouchDbNames.documentId(ID, text(in.get(ID)));
        String documentId = textField(document, "_id");
        if (documentId != null) {
            CouchDbNames.documentId("document._id", documentId);
        }
        if (inputId != null && documentId != null && !inputId.equals(documentId)) {
            throw new CouchDbConnectorException("Input 'id' and the document's '_id' differ; give one of them");
        }
        String id = inputId != null ? inputId : documentId;
        checkIdFits(c, id);
        String inputRev = optionalRevision(in);
        String documentRev = textField(document, "_rev");
        if (documentRev != null) {
            CouchDbNames.revision("document._rev", documentRev);
        }
        if (inputRev != null && documentRev != null && !inputRev.equals(documentRev)) {
            throw new CouchDbConnectorException("Input 'rev' and the document's '_rev' differ; give one of them");
        }
        String rev = inputRev != null ? inputRev : documentRev;
        if (rev != null && id == null) {
            throw new CouchDbConnectorException("A revision needs a document id ('id' or the document's '_id')");
        }
        String conflictErrorCode = text(in.get(CONFLICT_ERROR_CODE));
        ObjectNode body = document.deepCopy();
        body.remove("_id");
        body.remove("_rev");
        if (rev != null) {
            body.put("_rev", rev);
        }
        RestClient.Response response;
        try {
            response = id == null
                    ? c.rest().execute("POST", "/" + database, body.toString(), Set.of())
                    : c.rest().execute("PUT", docPath(database, id), body.toString(), Set.of());
        } catch (CouchDbConnectorException e) {
            if (e.getStatus() == 409) {
                throw conflict(conflictErrorCode, "couchdb-put", id, database, rev, e);
            }
            throw e;
        }
        requireStored(response, "couchdb-put", id, database);
        Map<String, Object> out = new LinkedHashMap<>();
        // the write is confirmed: from here on nothing fails the call (ERR-9), an unreadable confirmation is logged
        String confirmedId = confirmedId(response.body(), id, "couchdb-put", database);
        out.put(ID, confirmedId);
        out.put(
                REV,
                confirmedRevision(response.body(), confirmedId != null ? confirmedId : id, "couchdb-put", database));
        return out;
    }

    // ------------------------------------------------------------------ delete

    private Map<String, Object> delete(CouchDbConnection c, String database, Map<String, Object> in) {
        String id = CouchDbNames.documentId(ID, required(in, ID));
        String rev = optionalRevision(in);
        if (rev == null) {
            throw new CouchDbConnectorException(
                    "Input 'rev' is required: CouchDB deletes only the revision that was read");
        }
        checkIdFits(c, id);
        boolean allowMissing = bool(ALLOW_MISSING, in.get(ALLOW_MISSING), false);
        String conflictErrorCode = text(in.get(CONFLICT_ERROR_CODE));
        RestClient.Response response;
        try {
            response =
                    c.rest().execute("DELETE", docPath(database, id) + new Query().add("rev", rev), null, Set.of(404));
        } catch (CouchDbConnectorException e) {
            if (e.getStatus() == 409) {
                throw conflict(conflictErrorCode, "couchdb-delete", id, database, rev, e);
            }
            throw e;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (response.status() == 404) {
            missingDocument(response, id, database, null, allowMissing);
            out.put(DELETED, false);
            out.put(ID, id);
            out.put(REV, null);
            return out;
        }
        requireStored(response, "couchdb-delete", id, database);
        out.put(DELETED, true);
        out.put(ID, id);
        out.put(REV, confirmedRevision(response.body(), id, "couchdb-delete", database));
        return out;
    }

    /**
     * CouchDB answers 202 when it accepted a write that is not (yet) stored on disk, on a cluster when the write quorum
     * was not met. The call fails instead of reporting a revision that may not exist; the write may still be applied.
     */
    private static void requireStored(RestClient.Response response, String what, String id, String database) {
        if (response.status() == 202) {
            throw new CouchDbConnectorException(
                    what + (id == null ? "" : " of document '" + id + "'") + " on database '" + database
                            + "': CouchDB answered 202 Accepted, so the write is not confirmed as stored (a cluster"
                            + " that missed its write quorum); it may still be applied: read the document before"
                            + " retrying",
                    202,
                    null);
        }
    }

    /** A revision conflict: the BPMN error the call asked for, otherwise a failure with status 409. */
    private static RuntimeException conflict(
            String errorCode, String what, String id, String database, String rev, CouchDbConnectorException cause) {
        String message = "Revision conflict: document '" + id + "' in database '" + database + "' "
                + (rev == null
                        ? "already exists (give the revision that was read to update it)"
                        : "has changed since revision " + rev + " was read");
        if (errorCode != null) {
            LOG.debug("{}: {}; throwing BPMN error '{}'", what, message, errorCode);
            return new BpmnError(errorCode, message, cause);
        }
        return new CouchDbConnectorException(
                message + " (set conflictErrorCode to handle the conflict with an error boundary event)", 409, cause);
    }

    // ------------------------------------------------------------------ bulk

    private Map<String, Object> bulk(
            CouchDbConnection c, String database, Map<String, Object> in, Map<String, Object> ph) {
        ArrayNode documents = JsonValues.toArray(DOCUMENTS, in.get(DOCUMENTS), ph);
        if (documents == null || documents.isEmpty()) {
            throw new CouchDbConnectorException("Input 'documents' is required and must not be empty");
        }
        if (documents.size() > MAX_BULK_DOCUMENTS) {
            throw new CouchDbConnectorException("'documents' has " + documents.size() + " entries; at most "
                    + MAX_BULK_DOCUMENTS + " are sent in one call");
        }
        boolean failOnError = bool(FAIL_ON_ERROR, in.get(FAIL_ON_ERROR), true);
        // validate everything before anything is sent: a bad document must not leave a half-written bulk behind
        for (int i = 0; i < documents.size(); i++) {
            JsonNode document = documents.get(i);
            String where = "'documents'[" + i + "]";
            if (!document.isObject()) {
                throw new CouchDbConnectorException(where + " must be a JSON object, but is " + document.getNodeType());
            }
            String id = textField(document, "_id");
            if (id != null) {
                CouchDbNames.documentId(where + "._id", id);
            }
            String rev = textField(document, "_rev");
            if (rev != null) {
                CouchDbNames.revision(where + "._rev", rev);
                if (id == null) {
                    throw new CouchDbConnectorException(where + " has a '_rev' but no '_id'");
                }
            }
            JsonNode deleted = document.get("_deleted");
            if (deleted != null && (!deleted.isBoolean() || (deleted.asBoolean() && rev == null))) {
                throw new CouchDbConnectorException(
                        where + ": '_deleted' must be true or false, and a deletion needs '_id' and '_rev'");
            }
        }
        ObjectNode request = JsonValues.JSON.createObjectNode();
        request.set("docs", documents);
        RestClient.Response response =
                c.rest().execute("POST", "/" + database + "/_bulk_docs", request.toString(), Set.of());

        requireStored(response, "couchdb-bulk", null, database);
        Map<String, Object> out = new LinkedHashMap<>();
        JsonNode items = response.body();
        if (!items.isArray() || items.size() != documents.size()) {
            // CouchDB confirmed the request: the documents it wrote stay written whatever the answer says (ERR-9)
            LOG.warn(
                    "couchdb-bulk on database '{}': CouchDB accepted {} document(s) with HTTP {} but answered with {}"
                            + " instead of one result per document; the outputs are left unset",
                    database,
                    documents.size(),
                    response.status(),
                    items.isArray() ? items.size() + " result(s)" : "a " + items.getNodeType());
            for (String name : CouchDbOperation.BULK.outputs()) {
                out.put(name, null);
            }
            return out;
        }
        long written = 0;
        List<Object> failures = new ArrayList<>();
        List<Object> conflicts = new ArrayList<>();
        List<Object> results = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            JsonNode item = items.get(i);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put(
                    "id",
                    item.path("id").isTextual()
                            ? ServerText.shorten(item.get("id").asText(), CouchDbNames.MAX_ID_BYTES)
                            : null);
            if (item.path("error").isTextual()) {
                String error = ServerText.shorten(item.get("error").asText());
                String reason = ServerText.shorten(item.path("reason").asText(""));
                result.put("error", error);
                result.put("reason", reason);
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("position", i);
                failure.put("id", result.get("id"));
                failure.put("error", error);
                failure.put("reason", reason);
                failures.add(failure);
                if ("conflict".equals(error)) {
                    conflicts.add(result.get("id"));
                }
            } else {
                written++;
                result.put(
                        "rev",
                        item.path("rev").isTextual()
                                ? ServerText.shorten(item.get("rev").asText(), CouchDbNames.MAX_REVISION_CHARS)
                                : null);
            }
            results.add(result);
        }
        if (failOnError && !failures.isEmpty()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> first = (Map<String, Object>) failures.get(0);
            throw new CouchDbConnectorException(failures.size() + " of " + documents.size()
                    + " document(s) were rejected by database '" + database + "' (" + written
                    + " written; a bulk is not transactional; " + conflicts.size() + " conflict(s)); first failure:"
                    + " position " + first.get("position") + ", id '" + first.get("id") + "': " + first.get("error")
                    + (first.get("reason").toString().isEmpty() ? "" : ": " + first.get("reason"))
                    + " (set failOnError to false to get the rejections as the outputs failures and conflicts)");
        }
        out.put(WRITTEN, written);
        out.put(FAILED, (long) failures.size());
        out.put(FAILURES, failures);
        out.put(CONFLICTS, conflicts);
        out.put(RESULTS, results);
        return out;
    }

    // ------------------------------------------------------------------ find

    private Map<String, Object> find(
            CouchDbConnection c, String database, Map<String, Object> in, Map<String, Object> ph) {
        ObjectNode selector = JsonValues.toObject(SELECTOR, in.get(SELECTOR), ph);
        if (selector == null) {
            throw new CouchDbConnectorException(
                    "Input 'selector' is required ({} must be written out to match every document)");
        }
        ResultFormat format =
                in.get(RESULT_FORMAT) == null ? ResultFormat.DOCUMENTS : ResultFormat.parse(in.get(RESULT_FORMAT));
        boolean json = resultAsJson(in);
        boolean allowEmpty = bool(ALLOW_EMPTY, in.get(ALLOW_EMPTY), false);
        if (in.get(ALLOW_EMPTY) != null && format != ResultFormat.SINGLE_DOCUMENT) {
            throw new CouchDbConnectorException("'allowEmpty' only applies to resultFormat SINGLE_DOCUMENT");
        }
        Integer requested = integer(LIMIT, in.get(LIMIT));
        if (format == ResultFormat.SINGLE_DOCUMENT && requested != null) {
            throw new CouchDbConnectorException("'limit' does not apply to resultFormat SINGLE_DOCUMENT");
        }
        int limit = format == ResultFormat.SINGLE_DOCUMENT ? 1 : limit(c, requested);
        Integer skip = integer(SKIP, in.get(SKIP));

        ObjectNode request = JsonValues.JSON.createObjectNode();
        request.set("selector", selector);
        // one more than asked tells whether there are more matches
        request.put("limit", limit + 1);
        if (skip != null) {
            request.put("skip", skip);
        }
        List<String> fields = names(FIELDS, in.get(FIELDS));
        if (fields != null) {
            if (fields.isEmpty()) {
                throw new CouchDbConnectorException("'fields' must name at least one field");
            }
            fields.forEach(request.putArray("fields")::add);
        }
        JsonNode sort = sort(in.get(SORT), ph);
        if (sort != null) {
            request.set("sort", sort);
        }
        List<String> useIndex = names(USE_INDEX, in.get(USE_INDEX));
        if (useIndex != null) {
            if (useIndex.size() == 1) {
                request.put("use_index", useIndex.get(0));
            } else if (useIndex.size() == 2) {
                useIndex.forEach(request.putArray("use_index")::add);
            } else {
                throw new CouchDbConnectorException(
                        "'useIndex' must be a design document name or a design document and an index name");
            }
        }
        JsonNode body = c.rest()
                .execute("POST", "/" + database + "/_find", request.toString(), Set.of())
                .body();
        JsonNode docs = body.path("docs");
        if (!docs.isArray()) {
            throw new CouchDbConnectorException("CouchDB answered the find on database '" + database
                    + "' without a 'docs' list; not a CouchDB find answer");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        boolean hasMore = docs.size() > limit;
        if (format == ResultFormat.SINGLE_DOCUMENT) {
            if (docs.size() > 1) {
                throw new CouchDbConnectorException(
                        "resultFormat SINGLE_DOCUMENT, but the selector matches more than one document in database '"
                                + database + "'");
            }
            if (docs.isEmpty() && !allowEmpty) {
                throw new CouchDbConnectorException(
                        "resultFormat SINGLE_DOCUMENT, but the selector matches no document in database '" + database
                                + "' (set allowEmpty to treat that as a result)");
            }
            out.put(RESULT, docs.isEmpty() ? null : mapped(docs.get(0), json));
            out.put(COUNT, (long) docs.size());
            out.put(HAS_MORE, false);
        } else {
            ArrayNode page = JsonValues.JSON.createArrayNode();
            for (int i = 0; i < Math.min(limit, docs.size()); i++) {
                page.add(docs.get(i));
            }
            out.put(RESULT, mapped(page, json));
            out.put(COUNT, (long) page.size());
            out.put(HAS_MORE, hasMore);
        }
        // server text of no fixed length: shortened, also to the string-variable-limit, so that it always fits
        out.put(
                WARNING,
                body.path("warning").isTextual()
                        ? ServerText.shorten(
                                body.get("warning").asText(), Math.min(ServerText.MAX, c.stringVariableLimit()))
                        : null);
        return out;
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
            if (parts.length == 1) {
                return JsonValues.JSON.createArrayNode().add(parts[0].trim());
            }
            String direction = parts[1].trim().toLowerCase(Locale.ROOT);
            if (!direction.equals("asc") && !direction.equals("desc")) {
                throw new CouchDbConnectorException("'sort' direction must be asc or desc, but is '" + parts[1] + "'");
            }
            return JsonValues.JSON
                    .createArrayNode()
                    .add(JsonValues.JSON.createObjectNode().put(parts[0].trim(), direction));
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
        throw new CouchDbConnectorException("'sort' must be a JSON array, a sort object or a field name");
    }

    // ------------------------------------------------------------------ view

    private Map<String, Object> view(
            CouchDbConnection c, String database, Map<String, Object> in, Map<String, Object> ph) {
        String designDoc = CouchDbNames.segment(DESIGN_DOC, required(in, DESIGN_DOC));
        String view = CouchDbNames.segment(VIEW, required(in, VIEW));
        boolean json = resultAsJson(in);
        int limit = limit(c, integer(LIMIT, in.get(LIMIT)));
        for (String name : List.of(KEY, KEYS, START_KEY, END_KEY)) {
            if (in.containsKey(name) && in.get(name) == null) {
                // an unset process variable must not turn a keyed lookup into a read of every row
                throw new CouchDbConnectorException("Input '" + name + "' is null: omit it to read without a key, or"
                        + " use {\"$param\": \"<name>\"} for a JSON null key");
            }
        }
        JsonNode key = jsonValue(KEY, in, ph);
        JsonNode keys = jsonValue(KEYS, in, ph);
        JsonNode startKey = jsonValue(START_KEY, in, ph);
        JsonNode endKey = jsonValue(END_KEY, in, ph);
        if (keys != null && !keys.isArray()) {
            throw new CouchDbConnectorException("'keys' must be a JSON array, but is " + keys.getNodeType());
        }
        if (key != null && (keys != null || startKey != null || endKey != null)) {
            throw new CouchDbConnectorException("'key' cannot be combined with 'keys', 'startKey' or 'endKey'");
        }
        if (keys != null && (startKey != null || endKey != null)) {
            throw new CouchDbConnectorException("'keys' cannot be combined with 'startKey' or 'endKey'");
        }
        Integer groupLevel = integer(GROUP_LEVEL, in.get(GROUP_LEVEL));
        ObjectNode request = JsonValues.JSON.createObjectNode();
        putIfPresent(request, "key", key);
        putIfPresent(request, "keys", keys);
        putIfPresent(request, "start_key", startKey);
        putIfPresent(request, "end_key", endKey);
        putIfPresent(request, "inclusive_end", optionalBool(INCLUSIVE_END, in.get(INCLUSIVE_END)));
        putIfPresent(request, "descending", optionalBool(DESCENDING, in.get(DESCENDING)));
        putIfPresent(request, "include_docs", optionalBool(INCLUDE_DOCS, in.get(INCLUDE_DOCS)));
        putIfPresent(request, "reduce", optionalBool(REDUCE, in.get(REDUCE)));
        putIfPresent(request, "group", optionalBool(GROUP, in.get(GROUP)));
        if (groupLevel != null) {
            request.put("group_level", groupLevel);
        }
        Integer skip = integer(SKIP, in.get(SKIP));
        if (skip != null) {
            request.put("skip", skip);
        }
        request.put("limit", limit + 1);
        String path =
                "/" + database + "/_design/" + CouchDbNames.encode(designDoc) + "/_view/" + CouchDbNames.encode(view);
        JsonNode body =
                c.rest().execute("POST", path, request.toString(), Set.of()).body();
        JsonNode rows = body.path("rows");
        if (!rows.isArray()) {
            throw new CouchDbConnectorException("CouchDB answered the query of view '" + designDoc + "/" + view
                    + "' without a 'rows' list; not a CouchDB view answer");
        }
        ArrayNode page = JsonValues.JSON.createArrayNode();
        for (int i = 0; i < Math.min(limit, rows.size()); i++) {
            page.add(rows.get(i));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(RESULT, mapped(page, json));
        out.put(COUNT, (long) page.size());
        out.put(HAS_MORE, rows.size() > limit);
        out.put(
                TOTAL_ROWS,
                body.path("total_rows").isIntegralNumber()
                        ? body.get("total_rows").asLong()
                        : null);
        out.put(
                OFFSET,
                body.path("offset").isIntegralNumber() ? body.get("offset").asLong() : null);
        return out;
    }

    private static JsonNode jsonValue(String name, Map<String, Object> in, Map<String, Object> ph) {
        JsonNode node = JsonValues.toNode(name, in.get(name));
        if (node != null && node.isMissingNode()) {
            throw new CouchDbConnectorException("Input '" + name + "' is blank: omit it, or give a JSON value");
        }
        return node == null ? null : JsonValues.fill(name, node, ph);
    }

    private static void putIfPresent(ObjectNode request, String field, JsonNode value) {
        if (value != null) {
            request.set(field, value);
        }
    }

    private static void putIfPresent(ObjectNode request, String field, Boolean value) {
        if (value != null) {
            request.put(field, value);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String database(CouchDbConnection c, Map<String, Object> in) {
        String database = text(in.get(DATABASE));
        if (database == null) {
            database = c.defaultDatabase();
        }
        if (database == null) {
            throw new CouchDbConnectorException(
                    "No 'database' given and connection '" + c.name() + "' has no default-database");
        }
        return CouchDbNames.encode(CouchDbNames.database(database.trim()));
    }

    private static String docPath(String database, String id) {
        return "/" + database + "/" + CouchDbNames.encode(id);
    }

    private static int limit(CouchDbConnection c, Integer requested) {
        int limit = requested == null ? c.defaultLimit() : requested;
        if (limit < 1) {
            throw new CouchDbConnectorException("'limit' must be at least 1, but is " + limit);
        }
        if (limit > c.maxLimit()) {
            throw new CouchDbConnectorException("'limit' " + limit + " exceeds the maximum of " + c.maxLimit()
                    + " of connection '" + c.name() + "' (max-limit)");
        }
        return limit;
    }

    private static String optionalRevision(Map<String, Object> in) {
        String rev = text(in.get(REV));
        return rev == null ? null : CouchDbNames.revision(REV, rev.trim());
    }

    private static String textField(JsonNode document, String field) {
        JsonNode value = document.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new CouchDbConnectorException(
                    "The document's '" + field + "' must be a text, but is " + value.getNodeType());
        }
        return value.asText();
    }

    /** The id of a confirmed write; logged and left unset when the answer does not carry a usable one (ERR-9). */
    private static String confirmedId(JsonNode body, String sent, String what, String database) {
        JsonNode id = body.path("id");
        if (id.isTextual()
                && (sent == null || sent.equals(id.asText()))
                && id.asText().getBytes(StandardCharsets.UTF_8).length <= CouchDbNames.MAX_ID_BYTES) {
            return id.asText();
        }
        LOG.warn(
                "{} on database '{}': CouchDB confirmed the write but its answer has no usable 'id'; the output 'id'"
                        + " is left unset",
                what,
                database);
        return null;
    }

    /** The revision of a confirmed write; logged and left unset when the answer does not carry a valid one (ERR-9). */
    private static String confirmedRevision(JsonNode body, String id, String what, String database) {
        JsonNode rev = body.path("rev");
        if (rev.isTextual()) {
            try {
                return CouchDbNames.revision("rev", rev.asText());
            } catch (CouchDbConnectorException e) {
                LOG.debug("{}: the answer's rev is not a CouchDB revision", what, e);
            }
        }
        LOG.warn(
                "{} of document '{}' on database '{}': CouchDB confirmed the write but its answer has no valid 'rev';"
                        + " the output 'rev' is left unset",
                what,
                id,
                database);
        return null;
    }

    private static String required(Map<String, Object> in, String name) {
        String value = text(in.get(name));
        if (value == null) {
            throw new CouchDbConnectorException("Input '" + name + "' is required");
        }
        return value;
    }

    private static boolean resultAsJson(Map<String, Object> in) {
        Object value = in.get(RESULT_AS);
        if (value == null) {
            return false;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (text.equals("json")) {
            // before the request: a missing Spin must not fail a step after its read or view already ran
            SpinJson.requireAvailable();
            return true;
        }
        if (text.equals("map")) {
            return false;
        }
        throw new CouchDbConnectorException("'resultAs' must be map or json, but is '" + value + "'");
    }

    private static Object mapped(JsonNode node, boolean json) {
        return json ? SpinJson.parse(node.toString()) : JsonValues.toJava(node);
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
