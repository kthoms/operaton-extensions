/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.spin.json.SpinJsonNode;

/** Every operation against a real CouchDB 3: the request that is sent, the mapped answer, conflicts and failures. */
class CouchDbOperationsIT {

    static CouchDbOperations operations;
    String db;

    @BeforeAll
    static void connect() {
        CouchDbConnectionProperties limited = CouchDbSupport.properties();
        limited.setDefaultLimit(2);
        limited.setMaxLimit(3);
        CouchDbConnectionProperties wrongPassword = CouchDbSupport.properties();
        wrongPassword.setPassword("not-the-password");
        operations = new CouchDbOperations(new CouchDbClientRegistry(
                Map.of("default", CouchDbSupport.properties(), "limited", limited, "wrong", wrongPassword)));
    }

    @BeforeEach
    void database() {
        db = CouchDbSupport.newDatabase();
    }

    private Map<String, Object> run(CouchDbOperation operation, Map<String, Object> inputs) {
        if (!inputs.containsKey("database")) {
            inputs.put("database", db);
        }
        return operations.execute(operation, inputs);
    }

    // ------------------------------------------------------------------ put, get, delete

    @Test
    void putGetUpdateAndDeleteWithRevisions() {
        Map<String, Object> created = run(
                CouchDbOperation.PUT,
                in(
                        "id",
                        "insp-1",
                        "document",
                        "{\"site\": {\"$param\": \"site\"}, \"status\": \"OPEN\"}",
                        "site",
                        "S-7"));
        assertThat(created).containsOnlyKeys("id", "rev").containsEntry("id", "insp-1");
        String rev1 = (String) created.get("rev");
        assertThat(rev1).startsWith("1-");

        Map<String, Object> read = run(CouchDbOperation.GET, in("id", "insp-1"));
        assertThat(read)
                .containsEntry("found", true)
                .containsEntry("id", "insp-1")
                .containsEntry("rev", rev1);
        @SuppressWarnings("unchecked")
        Map<String, Object> document = (Map<String, Object>) read.get("result");
        assertThat(document)
                .containsEntry("_id", "insp-1")
                .containsEntry("_rev", rev1)
                .containsEntry("site", "S-7")
                .containsEntry("status", "OPEN");

        Map<String, Object> updated = run(
                CouchDbOperation.PUT,
                in("id", "insp-1", "rev", rev1, "document", Map.of("site", "S-7", "status", "CLOSED")));
        String rev2 = (String) updated.get("rev");
        assertThat(rev2).startsWith("2-");
        assertThat(CouchDbSupport.document(db, "insp-1").path("status").asText())
                .isEqualTo("CLOSED");

        // an older revision can still be read while CouchDB keeps it
        @SuppressWarnings("unchecked")
        Map<String, Object> old = (Map<String, Object>)
                run(CouchDbOperation.GET, in("id", "insp-1", "rev", rev1)).get("result");
        assertThat(old).containsEntry("status", "OPEN");

        Map<String, Object> deleted = run(CouchDbOperation.DELETE, in("id", "insp-1", "rev", rev2));
        assertThat(deleted).containsEntry("deleted", true).containsEntry("id", "insp-1");
        assertThat((String) deleted.get("rev")).startsWith("3-");
        assertThat(CouchDbSupport.document(db, "insp-1")).isNull();
    }

    @Test
    void aDocumentWithoutIdGetsTheServersUuidAndTheDocumentsIdAndRevAreUsed() {
        Map<String, Object> created = run(CouchDbOperation.PUT, in("document", "{\"kind\": \"note\"}"));
        assertThat((String) created.get("id")).matches("[0-9a-f]{32}");
        assertThat(CouchDbSupport.document(db, (String) created.get("id"))
                        .path("kind")
                        .asText())
                .isEqualTo("note");

        String rev = CouchDbSupport.store(db, "d-1", "{\"v\": 1}");
        Map<String, Object> updated =
                run(CouchDbOperation.PUT, in("document", Map.of("_id", "d-1", "_rev", rev, "v", 2)));
        assertThat(updated).containsEntry("id", "d-1");
        assertThat(CouchDbSupport.document(db, "d-1").path("v").asInt()).isEqualTo(2);
    }

    @Test
    void aStaleRevisionIsAConflictThatFailsWithStatus409() {
        String rev1 = CouchDbSupport.store(db, "d-1", "{\"v\": 1}");
        CouchDbSupport.store(db, "d-1", "{\"_rev\": \"" + rev1 + "\", \"v\": 2}");

        assertThatThrownBy(() -> run(CouchDbOperation.PUT, in("id", "d-1", "rev", rev1, "document", "{\"v\": 3}")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(409))
                .hasMessageContaining("couchdb-put on connection 'default'")
                .hasMessageContaining("Revision conflict: document 'd-1' in database '" + db
                        + "' has changed since revision " + rev1 + " was read")
                .hasMessageContaining("conflictErrorCode");
        assertThat(CouchDbSupport.document(db, "d-1").path("v").asInt()).isEqualTo(2);
    }

    @Test
    void aConflictBecomesTheBpmnErrorOfConflictErrorCode() {
        String rev1 = CouchDbSupport.store(db, "d-1", "{\"v\": 1}");
        String rev2 = CouchDbSupport.store(db, "d-1", "{\"_rev\": \"" + rev1 + "\", \"v\": 2}");

        assertThatThrownBy(() -> run(
                        CouchDbOperation.PUT,
                        in("id", "d-1", "rev", rev1, "document", "{\"v\": 3}", "conflictErrorCode", "CHANGED")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("CHANGED"))
                .hasMessageContaining("has changed since revision " + rev1);
        // an existing id without a revision is a conflict as well
        assertThatThrownBy(() ->
                        run(CouchDbOperation.PUT, in("id", "d-1", "document", "{}", "conflictErrorCode", "EXISTS")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("EXISTS"))
                .hasMessageContaining("already exists");
        // and so is a delete of an old revision
        assertThatThrownBy(() ->
                        run(CouchDbOperation.DELETE, in("id", "d-1", "rev", rev1, "conflictErrorCode", "CHANGED")))
                .isInstanceOf(BpmnError.class);
        assertThatThrownBy(() -> run(CouchDbOperation.DELETE, in("id", "d-1", "rev", rev1)))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(409));
        assertThat(CouchDbSupport.document(db, "d-1").path("_rev").asText()).isEqualTo(rev2);
    }

    @Test
    void aMissingDocumentFailsUnlessAllowedAndAMissingDatabaseAlwaysFails() {
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "nope")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404))
                .hasMessageContaining("Document 'nope' not found in database '" + db + "' (missing;");
        assertThat(run(CouchDbOperation.GET, in("id", "nope", "allowMissing", true)))
                .containsEntry("found", false)
                .containsEntry("result", null)
                .containsEntry("id", "nope")
                .containsEntry("rev", null);

        String rev = CouchDbSupport.store(db, "gone", "{}");
        CouchDbSupport.request("DELETE", "/" + db + "/gone?rev=" + rev, null);
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "gone"))).hasMessageContaining("(deleted;");
        assertThat(run(CouchDbOperation.DELETE, in("id", "gone", "rev", rev, "allowMissing", "true")))
                .containsEntry("deleted", false)
                .containsEntry("rev", null);
        assertThatThrownBy(() -> run(CouchDbOperation.DELETE, in("id", "gone", "rev", rev)))
                .hasMessageContaining("not found")
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404));

        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("database", "nosuchdb", "id", "x", "allowMissing", true)))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404))
                .hasMessageContaining("Database does not exist");
        assertThatThrownBy(() -> run(CouchDbOperation.PUT, in("database", "nosuchdb", "id", "x", "document", "{}")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404))
                .hasMessageContaining("not_found");
    }

    @Test
    void resultAsJsonReturnsASpinValue() {
        CouchDbSupport.store(db, "d-1", "{\"items\": [{\"sku\": \"A\"}]}");

        Object result =
                run(CouchDbOperation.GET, in("id", "d-1", "resultAs", "json")).get("result");

        assertThat(result).isInstanceOf(SpinJsonNode.class);
        assertThat(((SpinJsonNode) result).jsonPath("$.items[0].sku").stringValue())
                .isEqualTo("A");
    }

    @Test
    void wrongCredentialsFailWithStatus401AndNeverShowThePassword() {
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("connection", "wrong", "id", "x")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(401))
                .hasMessageContaining("unauthorized")
                .hasMessageNotContaining("not-the-password")
                .hasMessageNotContaining(CouchDbSupport.PASSWORD);
    }

    // ------------------------------------------------------------------ bulk

    @Test
    void bulkWritesUpdatesAndDeletesAndReportsConflictsAsDataWhenAsked() {
        Map<String, Object> first = run(
                CouchDbOperation.BULK,
                in("documents", List.of(Map.of("_id", "a", "v", 1), Map.of("_id", "b", "v", 1), Map.of("_id", "z"))));
        assertThat(first)
                .containsEntry("written", 3L)
                .containsEntry("failed", 0L)
                .containsEntry("conflicts", List.of());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results = (List<Map<String, Object>>) first.get("results");
        assertThat(results).extracting(r -> r.get("id")).containsExactly("a", "b", "z");
        String revA = (String) results.get(0).get("rev");
        String revZ = (String) results.get(2).get("rev");
        CouchDbSupport.store(db, "b", "{\"_rev\": \"" + results.get(1).get("rev") + "\", \"v\": 9}");

        Map<String, Object> second = run(
                CouchDbOperation.BULK,
                in(
                        "documents",
                        "[{\"_id\": \"a\", \"_rev\": \"" + revA + "\", \"v\": 2},"
                                + " {\"_id\": \"b\", \"_rev\": \""
                                + results.get(1).get("rev") + "\", \"v\": 2},"
                                + " {\"_id\": \"z\", \"_rev\": \"" + revZ + "\", \"_deleted\": true},"
                                + " {\"_id\": \"c\", \"v\": {\"$param\": \"value\"}}]",
                        "value",
                        7,
                        "failOnError",
                        false));

        assertThat(second)
                .containsEntry("written", 3L)
                .containsEntry("failed", 1L)
                .containsEntry("conflicts", List.of("b"));
        assertThat(second.get("failures"))
                .isEqualTo(List.of(
                        Map.of("position", 1, "id", "b", "error", "conflict", "reason", "Document update conflict.")));
        assertThat(CouchDbSupport.document(db, "a").path("v").asInt()).isEqualTo(2);
        assertThat(CouchDbSupport.document(db, "b").path("v").asInt()).isEqualTo(9);
        assertThat(CouchDbSupport.document(db, "c").path("v").asInt()).isEqualTo(7);
        assertThat(CouchDbSupport.document(db, "z")).isNull();
    }

    @Test
    void aRejectedBulkDocumentFailsTheCallByDefaultNamingWhatWasWritten() {
        CouchDbSupport.store(db, "a", "{}");

        assertThatThrownBy(() -> run(CouchDbOperation.BULK, in("documents", "[{\"_id\": \"a\"}, {\"_id\": \"n\"}]")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("1 of 2 document(s) were rejected by database '" + db + "' (1 written")
                .hasMessageContaining("1 conflict(s)")
                .hasMessageContaining("position 0, id 'a': conflict");
        assertThat(CouchDbSupport.document(db, "n")).isNotNull();
    }

    @Test
    void anInvalidBulkDocumentIsRefusedBeforeAnythingIsSent() {
        assertThatThrownBy(() -> run(CouchDbOperation.BULK, in("documents", "[{\"_id\": \"ok\"}, 42]")))
                .hasMessageContaining("'documents'[1] must be a JSON object");
        assertThatThrownBy(() -> run(CouchDbOperation.BULK, in("documents", "[{\"_rev\": \"1-abc\"}]")))
                .hasMessageContaining("has a '_rev' but no '_id'");
        assertThatThrownBy(() -> run(CouchDbOperation.BULK, in("documents", "[{\"_id\": \"_design/x\"}]")))
                .hasMessageContaining("must not start with '_'");
        assertThatThrownBy(() -> run(CouchDbOperation.BULK, in("documents", "[]")))
                .hasMessageContaining("'documents' is required and must not be empty");
        assertThat(CouchDbSupport.document(db, "ok")).isNull();
    }

    // ------------------------------------------------------------------ find

    private void inspections() {
        run(
                CouchDbOperation.BULK,
                in(
                        "documents",
                        "[{\"_id\": \"i1\", \"site\": \"S-1\", \"status\": \"OPEN\", \"due\": 3},"
                                + " {\"_id\": \"i2\", \"site\": \"S-1\", \"status\": \"OPEN\", \"due\": 1},"
                                + " {\"_id\": \"i3\", \"site\": \"S-1\", \"status\": \"OPEN\", \"due\": 2},"
                                + " {\"_id\": \"i4\", \"site\": \"S-1\", \"status\": \"CLOSED\", \"due\": 0},"
                                + " {\"_id\": \"i5\", \"site\": \"S-2\", \"status\": \"OPEN\", \"due\": 5}]"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void findWithUseIndexNamesTheDesignDocumentOrTheDesignDocumentAndTheIndex() {
        inspections();
        CouchDbSupport.request(
                "POST",
                "/" + db + "/_index",
                "{\"index\": {\"fields\": [\"due\"]}, \"ddoc\": \"ddoc-due\", \"name\": \"by-due\","
                        + " \"type\": \"json\"}");
        CouchDbSupport.request(
                "POST",
                "/" + db + "/_index",
                "{\"index\": {\"fields\": [\"status\"]}, \"ddoc\": \"ddoc-status\", \"name\": \"by-status\","
                        + " \"type\": \"json\"}");
        String selector = "{\"due\": {\"$gte\": 1}}";

        Map<String, Object> byDesignDoc = run(
                CouchDbOperation.FIND,
                in("selector", selector, "sort", "due", "fields", "_id", "useIndex", "ddoc-due"));
        Map<String, Object> byBoth = run(
                CouchDbOperation.FIND,
                in("selector", selector, "sort", "due", "fields", "_id", "useIndex", List.of("ddoc-due", "by-due")));

        for (Map<String, Object> page : List.of(byDesignDoc, byBoth)) {
            assertThat((List<Map<String, Object>>) page.get("result"))
                    .containsExactly(
                            Map.of("_id", "i2"), Map.of("_id", "i3"), Map.of("_id", "i1"), Map.of("_id", "i5"));
            // the index serves the sorted query: CouchDB has nothing to warn about
            assertThat(page)
                    .containsEntry("count", 4L)
                    .containsEntry("hasMore", false)
                    .containsEntry("warning", null);
        }
        // a named index that cannot serve the query is reported by CouchDB, which proves useIndex reaches it
        Map<String, Object> wrongIndex = run(
                CouchDbOperation.FIND,
                in(
                        "selector",
                        selector,
                        "sort",
                        "due",
                        "fields",
                        "_id",
                        "useIndex",
                        List.of("ddoc-status", "by-status")));
        assertThat(wrongIndex.get("warning"))
                .isEqualTo(
                        "_design/ddoc-status, by-status was not used because it is not a valid index for this query.");
    }

    @Test
    @SuppressWarnings("unchecked")
    void aCallTakesAPlaceholderValueFromTheParametersMapWithoutAParamReferenceInTheInputs() {
        inspections();

        Map<String, Object> page = run(
                CouchDbOperation.FIND,
                in(
                        "selector",
                        "{\"site\": {\"$param\": \"site\"}, \"status\": {\"$param\": \"status\"}}",
                        "parameters",
                        Map.of("site", "S-1", "status", "CLOSED"),
                        "fields",
                        "_id"));

        assertThat((List<Map<String, Object>>) page.get("result")).containsExactly(Map.of("_id", "i4"));
        assertThat(page).containsEntry("count", 1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void findReturnsAPageOfTheMatchesSortedWithHasMore() {
        inspections();
        CouchDbSupport.request(
                "POST", "/" + db + "/_index", "{\"index\": {\"fields\": [\"due\"]}, \"name\": \"by-due\"}");

        Map<String, Object> page = run(
                CouchDbOperation.FIND,
                in(
                        "selector",
                        "{\"site\": {\"$param\": \"site\"}, \"status\": \"OPEN\", \"due\": {\"$gte\": 0}}",
                        "site",
                        "S-1",
                        "sort",
                        "due",
                        "fields",
                        "_id, due",
                        "limit",
                        2));

        assertThat((List<Map<String, Object>>) page.get("result"))
                .containsExactly(Map.of("_id", "i2", "due", 1), Map.of("_id", "i3", "due", 2));
        assertThat(page)
                .containsEntry("count", 2L)
                .containsEntry("hasMore", true)
                .containsEntry("warning", null);

        Map<String, Object> rest = run(
                CouchDbOperation.FIND,
                in(
                        "selector",
                        Map.of("site", "S-1", "status", "OPEN", "due", Map.of("$gte", 0)),
                        "sort",
                        "[{\"due\": \"desc\"}]",
                        "skip",
                        2,
                        "limit",
                        "2"));
        assertThat((List<Map<String, Object>>) rest.get("result"))
                .extracting(d -> d.get("_id"))
                .containsExactly("i2");
        assertThat(rest).containsEntry("count", 1L).containsEntry("hasMore", false);
    }

    @Test
    void findWithoutAnIndexWarnsAndTheConnectionsLimitsApply() {
        inspections();

        Map<String, Object> page =
                run(CouchDbOperation.FIND, in("connection", "limited", "selector", "{\"status\": \"OPEN\"}"));
        assertThat(page).containsEntry("count", 2L).containsEntry("hasMore", true);
        assertThat((String) page.get("warning")).contains("No matching index found");

        assertThatThrownBy(() -> run(CouchDbOperation.FIND, in("connection", "limited", "selector", "{}", "limit", 4)))
                .hasMessageContaining("'limit' 4 exceeds the maximum of 3 of connection 'limited' (max-limit)");
        assertThatThrownBy(() -> run(CouchDbOperation.FIND, in("selector", "{}", "limit", 0)))
                .hasMessageContaining("'limit' must be at least 1");
        assertThatThrownBy(() -> run(CouchDbOperation.FIND, in("limit", 1)))
                .hasMessageContaining("'selector' is required");
        assertThatThrownBy(() -> run(CouchDbOperation.FIND, in("selector", "{\"status\": {\"$nope\": 1}}")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(400))
                .hasMessageContaining("invalid_operator");
    }

    @Test
    void singleDocumentFailsOnNoneOrSeveralMatches() {
        inspections();

        @SuppressWarnings("unchecked")
        Map<String, Object> one = (Map<String, Object>)
                run(CouchDbOperation.FIND, in("selector", "{\"site\": \"S-2\"}", "resultFormat", "single-document"))
                        .get("result");
        assertThat(one).containsEntry("_id", "i5");

        assertThatThrownBy(() -> run(
                        CouchDbOperation.FIND,
                        in("selector", "{\"site\": \"S-1\"}", "resultFormat", "SINGLE_DOCUMENT")))
                .hasMessageContaining("matches more than one document");
        assertThatThrownBy(() -> run(
                        CouchDbOperation.FIND,
                        in("selector", "{\"site\": \"S-9\"}", "resultFormat", "SINGLE_DOCUMENT")))
                .hasMessageContaining("matches no document");
        assertThat(run(
                        CouchDbOperation.FIND,
                        in("selector", "{\"site\": \"S-9\"}", "resultFormat", "SINGLE_DOCUMENT", "allowEmpty", true)))
                .containsEntry("result", null)
                .containsEntry("count", 0L);
    }

    @Test
    void aPlaceholderValueIsAlwaysAValueNeverAQueryOperator() {
        inspections();

        Map<String, Object> page = run(
                CouchDbOperation.FIND, in("selector", "{\"site\": {\"$param\": \"site\"}}", "site", "{\"$gt\": null}"));

        assertThat(page).containsEntry("count", 0L);
    }

    @Test
    void aQueryOperatorInsideAPlaceholderValueIsRefusedUnlessAllowed() {
        inspections();

        assertThatThrownBy(() -> run(
                        CouchDbOperation.FIND,
                        in("selector", "{\"site\": {\"$param\": \"site\"}}", "site", Map.of("$ne", "none"))))
                .hasMessageContaining("Placeholder value 'site' contains the key '$ne'")
                .hasMessageContaining("allowOperatorsInValues");
        assertThatThrownBy(() -> run(
                        CouchDbOperation.PUT,
                        in(
                                "id",
                                "x",
                                "document",
                                "{\"tags\": {\"$param\": \"tags\"}}",
                                "tags",
                                List.of(Map.of("ok", Map.of("$regex", ".*"))))))
                .hasMessageContaining("contains the key '$regex'");
        assertThat(CouchDbSupport.document(db, "x")).isNull();
        // a plain structure is fine, and so is an operator the model explicitly trusts
        assertThat(run(
                        CouchDbOperation.FIND,
                        in(
                                "selector",
                                "{\"site\": {\"$param\": \"site\"}}",
                                "site",
                                Map.of("$in", List.of("S-2")),
                                "allowOperatorsInValues",
                                true)))
                .containsEntry("count", 1L);
        assertThat(run(
                        CouchDbOperation.PUT,
                        in("id", "y", "document", "{\"tags\": {\"$param\": \"tags\"}}", "tags", List.of("a", "b"))))
                .containsEntry("id", "y");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "y", "allowOperatorsInValues", true)))
                .hasMessageContaining("Input 'allowOperatorsInValues' is not read by this operation");
    }

    // ------------------------------------------------------------------ view

    @Test
    @SuppressWarnings("unchecked")
    void viewQueriesByKeyKeysRangeAndReduce() {
        inspections();
        CouchDbSupport.store(
                db,
                "_design/inspections",
                "{\"views\": {\"by-status\": {\"map\": \"function (doc) { emit([doc.status, doc.site], doc.due); }\","
                        + " \"reduce\": \"_count\"}}}");

        Map<String, Object> byKey = run(
                CouchDbOperation.VIEW,
                in(
                        "designDoc",
                        "inspections",
                        "view",
                        "by-status",
                        "key",
                        "[\"OPEN\", {\"$param\": \"site\"}]",
                        "site",
                        "S-2",
                        "reduce",
                        false,
                        "includeDocs",
                        true));
        List<Map<String, Object>> rows = (List<Map<String, Object>>) byKey.get("result");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("id", "i5").containsEntry("key", List.of("OPEN", "S-2"));
        assertThat((Map<String, Object>) rows.get(0).get("doc")).containsEntry("due", 5);
        assertThat(byKey).containsEntry("totalRows", 5L).containsEntry("hasMore", false);

        Map<String, Object> range = run(
                CouchDbOperation.VIEW,
                in(
                        "designDoc",
                        "_design/inspections",
                        "view",
                        "by-status",
                        "startKey",
                        "[\"OPEN\"]",
                        "endKey",
                        "[\"OPEN\", {}]",
                        "reduce",
                        "false",
                        "limit",
                        3));
        assertThat((List<Map<String, Object>>) range.get("result"))
                .extracting(r -> r.get("id"))
                .containsExactly("i1", "i2", "i3");
        assertThat(range)
                .containsEntry("count", 3L)
                .containsEntry("hasMore", true)
                .containsEntry("offset", 1L);

        Map<String, Object> keys = run(
                CouchDbOperation.VIEW,
                in(
                        "designDoc",
                        "inspections",
                        "view",
                        "by-status",
                        "keys",
                        List.of(List.of("CLOSED", "S-1"), List.of("OPEN", "S-2")),
                        "reduce",
                        false,
                        "descending",
                        true));
        assertThat((List<Map<String, Object>>) keys.get("result"))
                .extracting(r -> r.get("id"))
                .containsExactly("i5", "i4"); // descending reverses the order of the keys

        Map<String, Object> counts = run(
                CouchDbOperation.VIEW,
                in("designDoc", "inspections", "view", "by-status", "group", true, "groupLevel", 1));
        assertThat((List<Map<String, Object>>) counts.get("result"))
                .containsExactly(
                        Map.of("key", List.of("CLOSED"), "value", 1), Map.of("key", List.of("OPEN"), "value", 4));
        assertThat(counts).containsEntry("totalRows", null).containsEntry("offset", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void viewInclusiveEndFalseLeavesOutTheRowsOfTheEndKey() {
        inspections();
        CouchDbSupport.store(
                db,
                "_design/inspections",
                "{\"views\": {\"by-status\": {\"map\": \"function (doc) { emit([doc.status, doc.site], doc.due); }\"}}}");
        Map<String, Object> inputs = in(
                "designDoc",
                "inspections",
                "view",
                "by-status",
                "startKey",
                "[\"OPEN\", \"S-1\"]",
                "endKey",
                "[\"OPEN\", \"S-2\"]");

        Map<String, Object> inclusive = run(CouchDbOperation.VIEW, new java.util.HashMap<>(inputs));
        inputs.put("inclusiveEnd", false);
        Map<String, Object> exclusive = run(CouchDbOperation.VIEW, inputs);

        assertThat((List<Map<String, Object>>) inclusive.get("result"))
                .extracting(r -> r.get("id"))
                .containsExactly("i1", "i2", "i3", "i5");
        assertThat((List<Map<String, Object>>) exclusive.get("result"))
                .extracting(r -> r.get("id"))
                .containsExactly("i1", "i2", "i3");
        assertThat(exclusive).containsEntry("count", 3L).containsEntry("hasMore", false);
    }

    @Test
    void anUnknownViewFailsWithCouchDbsReason() {
        assertThatThrownBy(() -> run(CouchDbOperation.VIEW, in("designDoc", "none", "view", "x")))
                .isInstanceOfSatisfying(
                        CouchDbConnectorException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(404))
                .hasMessageContaining("not_found");
        assertThatThrownBy(() -> run(CouchDbOperation.VIEW, in("designDoc", "a/b", "view", "x")))
                .hasMessageContaining("'designDoc' must be a name without '/'");
        assertThatThrownBy(
                        () -> run(CouchDbOperation.VIEW, in("designDoc", "d", "view", "v", "key", "1", "keys", "[1]")))
                .hasMessageContaining("'key' cannot be combined");
    }

    // ------------------------------------------------------------------ inputs

    @Test
    void namesThatWouldChangeTheRequestPathAreRefused() {
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "_design/inspections")))
                .hasMessageContaining("'id' must not start with '_'");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "..")))
                .hasMessageContaining("must not contain a '.' or '..' segment");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "a\nb")))
                .hasMessageContaining("must not contain control characters");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "x".repeat(513))))
                .hasMessageContaining("must not be longer than 512 bytes");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("database", "Upper", "id", "x")))
                .hasMessageContaining("Database name 'Upper' is not valid");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("database", "_users", "id", "x")))
                .hasMessageContaining("is not valid");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "x", "rev", "abc")))
                .hasMessageContaining("'rev' is not a CouchDB revision");
    }

    @Test
    void anIdWithSlashesAndSpacesIsOneEncodedPathSegment() {
        Map<String, Object> created = run(CouchDbOperation.PUT, in("id", "site/7 north?x=1", "document", "{\"v\": 1}"));

        assertThat(created).containsEntry("id", "site/7 north?x=1");
        assertThat(run(CouchDbOperation.GET, in("id", "site/7 north?x=1"))).containsEntry("found", true);
        JsonNode all = CouchDbSupport.request("GET", "/" + db + "/_all_docs", null);
        assertThat(all.path("rows").get(0).path("id").asText()).isEqualTo("site/7 north?x=1");
    }

    @Test
    void misspeltOrForeignInputsFailTheCall() {
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "x", "alowMissing", true)))
                .hasMessageContaining("Input 'alowMissing' is not an input of this connector");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("id", "x", "limit", 3)))
                .hasMessageContaining("Input 'limit' is not read by this operation");
        assertThatThrownBy(() -> run(CouchDbOperation.DELETE, in("id", "x")))
                .hasMessageContaining("Input 'rev' is required");
        assertThatThrownBy(() -> run(CouchDbOperation.PUT, in("id", "x", "document", "{\"_deleted\": true}")))
                .hasMessageContaining("must not contain '_deleted'");
        assertThatThrownBy(() -> run(CouchDbOperation.PUT, in("id", "x", "document", "{\"_id\": \"y\"}")))
                .hasMessageContaining("Input 'id' and the document's '_id' differ");
        assertThatThrownBy(() -> run(CouchDbOperation.PUT, in("rev", "1-abc", "document", "{}")))
                .hasMessageContaining("A revision needs a document id");
        assertThatThrownBy(() -> run(CouchDbOperation.PUT, in("document", "{\"a\": 1} trailing")))
                .hasMessageContaining("'document' is not valid JSON");
        assertThatThrownBy(() -> run(CouchDbOperation.GET, in("database", null, "connection", "limited", "id", "x")))
                .hasMessageContaining("No 'database' given and connection 'limited' has no default-database");
    }
}
