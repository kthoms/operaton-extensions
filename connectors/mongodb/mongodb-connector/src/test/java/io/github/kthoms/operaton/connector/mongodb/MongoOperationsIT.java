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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.spin.json.SpinJsonNode;

/** Every operation against a real MongoDB (MongoDB 8 here, {@link MongoOperationsMongo7IT} runs it on 7). */
class MongoOperationsIT extends AbstractMongoIT {

    @Override
    String image() {
        return "mongo:8";
    }

    private void seedCustomers() {
        call(
                MongoOperation.INSERT,
                in(
                        "collection",
                        "customers",
                        "documents",
                        "[{\"_id\":\"C-1\",\"name\":\"Alice\",\"age\":31,\"tags\":[\"vip\"]},"
                                + "{\"_id\":\"C-2\",\"name\":\"Bob\",\"age\":25},"
                                + "{\"_id\":\"C-3\",\"name\":\"Carol\",\"age\":47}]"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object result) {
        return (List<Map<String, Object>>) result;
    }

    // ------------------------------------------------------------------ insert

    @Test
    void insertOneGeneratesAnObjectIdAndReturnsItAsHex() {
        Map<String, Object> out =
                call(MongoOperation.INSERT, in("collection", "orders", "document", Map.of("total", 10)));

        String id = (String) out.get("insertedId");
        assertThat(ObjectId.isValid(id)).isTrue();
        assertThat(out.get("insertedIds")).isEqualTo(List.of(id));
        assertThat(out.get("insertedCount")).isEqualTo(1);
        Document stored = collection("orders").find().first();
        assertThat(stored.get("_id")).isEqualTo(new ObjectId(id));
        assertThat(stored.getInteger("total")).isEqualTo(10);
    }

    @Test
    void insertManyReturnsTheIdsInOrder() {
        Map<String, Object> out = call(
                MongoOperation.INSERT,
                in("collection", "orders", "documents", List.of(Map.of("_id", "a"), Map.of("_id", "b"))));

        assertThat(out.get("insertedIds")).isEqualTo(List.of("a", "b"));
        assertThat(out.get("insertedId")).isEqualTo("a");
        assertThat(out.get("insertedCount")).isEqualTo(2);
        assertThat(collection("orders").countDocuments()).isEqualTo(2);
    }

    @Test
    void insertNeedsExactlyOneOfDocumentAndDocuments() {
        assertThatThrownBy(() -> call(MongoOperation.INSERT, in("collection", "orders")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("exactly one of 'document' and 'documents'");
        assertThatThrownBy(() ->
                        call(MongoOperation.INSERT, in("collection", "orders", "document", "{}", "documents", "[{}]")))
                .isInstanceOf(MongoConnectorException.class);
        assertThatThrownBy(() -> call(MongoOperation.INSERT, in("collection", "orders", "documents", "[]")))
                .hasMessageContaining("nothing to insert");
    }

    @Test
    void duplicateKeysFailWithTheServerErrorCode() {
        call(MongoOperation.INSERT, in("collection", "orders", "document", "{\"_id\": 1}"));

        assertThatThrownBy(() -> call(MongoOperation.INSERT, in("collection", "orders", "document", "{\"_id\": 1}")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("code 11000")
                .hasMessageContaining("mongodb-insert on connection 'default', shop.orders");
    }

    @Test
    void valuesKeepTheirTypesInBothDirections() {
        UUID uuid = UUID.randomUUID();
        Instant at = Instant.parse("2026-01-15T10:00:00.123Z");
        call(
                MongoOperation.INSERT,
                in(
                        "collection",
                        "typed",
                        "document",
                        in(
                                "_id",
                                "t1",
                                "price",
                                new BigDecimal("1234.50"),
                                "at",
                                at,
                                "uuid",
                                uuid,
                                "bytes",
                                new byte[] {1, 2, 3},
                                "big",
                                5_000_000_000L,
                                "small",
                                5,
                                "ratio",
                                0.25,
                                "nested",
                                in("list", List.of(1, "two", in("three", 3)), "nothing", null))));

        Document raw = collection("typed").find().first();
        assertThat(raw.get("price")).isInstanceOf(org.bson.types.Decimal128.class);
        assertThat(raw.get("at")).isInstanceOf(java.util.Date.class);
        assertThat(raw.get("big")).isInstanceOf(Long.class);
        assertThat(raw.get("small")).isInstanceOf(Integer.class);

        Map<String, Object> doc = list(call(MongoOperation.FIND, in("collection", "typed"))
                        .get("result"))
                .get(0);
        assertThat(doc.get("price")).isEqualTo(new BigDecimal("1234.50"));
        assertThat(doc.get("at")).isEqualTo(at);
        assertThat(doc.get("uuid")).isEqualTo(uuid);
        assertThat((byte[]) doc.get("bytes")).containsExactly(1, 2, 3);
        assertThat(doc.get("big")).isEqualTo(5_000_000_000L);
        assertThat(doc.get("small")).isEqualTo(5);
        assertThat(doc.get("ratio")).isEqualTo(0.25);
        assertThat(doc.get("nested")).isEqualTo(in("list", List.of(1, "two", in("three", 3)), "nothing", null));
    }

    // ------------------------------------------------------------------ find

    @Test
    void findReturnsFilteredSortedProjectedDocuments() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.FIND,
                in(
                        "collection", "customers",
                        "filter", "{\"age\": {\"$gte\": 30}}",
                        "sort", "{\"age\": -1}",
                        "projection", "{\"name\": 1}"));

        assertThat(list(out.get("result")))
                .containsExactly(in("_id", "C-3", "name", "Carol"), in("_id", "C-1", "name", "Alice"));
        assertThat(out.get("count")).isEqualTo(2);
        assertThat(out.get("truncated")).isEqualTo(false);
    }

    @Test
    void findWithoutMatchesReturnsAnEmptyList() {
        seedCustomers();

        Map<String, Object> out = call(MongoOperation.FIND, in("collection", "customers", "filter", "{\"age\": 1}"));

        assertThat(list(out.get("result"))).isEmpty();
        assertThat(out.get("count")).isEqualTo(0);
    }

    @Test
    void skipAndLimitPage() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.FIND,
                in("collection", "customers", "sort", "{\"_id\": 1}", "skip", 1, "maxDocuments", 1, "truncate", true));

        assertThat(list(out.get("result"))).extracting(d -> d.get("_id")).containsExactly("C-2");
        assertThat(out.get("truncated")).isEqualTo(true);
    }

    @Test
    void moreDocumentsThanMaxDocumentsFailUnlessTruncating() {
        seedCustomers();

        assertThatThrownBy(() -> call(MongoOperation.FIND, in("collection", "customers", "maxDocuments", 2)))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("more than 2 documents");
        Map<String, Object> exactly = call(MongoOperation.FIND, in("collection", "customers", "maxDocuments", 3));
        assertThat(list(exactly.get("result"))).hasSize(3);
        assertThat(exactly.get("truncated")).isEqualTo(false);
        Map<String, Object> cut = call(
                MongoOperation.FIND,
                in("collection", "customers", "maxDocuments", 2, "truncate", "true", "sort", "{\"_id\":1}"));
        assertThat(list(cut.get("result"))).extracting(d -> d.get("_id")).containsExactly("C-1", "C-2");
        assertThat(cut.get("truncated")).isEqualTo(true);
    }

    @Test
    void theConnectionDefaultLimitApplies() {
        MongoConnectionProperties limited = new MongoConnectionProperties();
        limited.setUri(mongo.getConnectionString());
        limited.setDatabase(DB);
        limited.setDefaultMaxDocuments(2);
        try (MongoClientRegistry small = new MongoClientRegistry(Map.of("default", limited), Map.of())) {
            seedCustomers();

            assertThatThrownBy(() -> new MongoOperations(small)
                            .execute(
                                    MongoOperation.FIND,
                                    in("collection", "customers"),
                                    MongoParameters.resolver(Map.of())))
                    .hasMessageContaining("more than 2 documents");
        }
    }

    @Test
    void singleDocumentAcceptsExactlyOne() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.FIND,
                in("collection", "customers", "filter", "{\"_id\": \"C-2\"}", "resultFormat", "SINGLE_DOCUMENT"));

        assertThat(out.get("result")).isEqualTo(in("_id", "C-2", "name", "Bob", "age", 25));
        assertThat(out.get("count")).isEqualTo(1);
    }

    @Test
    void singleDocumentFailsForSeveralOrNone() {
        seedCustomers();

        assertThatThrownBy(() ->
                        call(MongoOperation.FIND, in("collection", "customers", "resultFormat", "single_document")))
                .hasMessageContaining("more than one document");
        assertThatThrownBy(() -> call(
                        MongoOperation.FIND,
                        in(
                                "collection",
                                "customers",
                                "filter",
                                "{\"_id\": \"nope\"}",
                                "resultFormat",
                                "SINGLE_DOCUMENT")))
                .hasMessageContaining("no document")
                .hasMessageContaining("allowEmpty");
    }

    @Test
    void singleDocumentWithAllowEmptyYieldsNullAndAnErrorCodeRaisesABpmnError() {
        Map<String, Object> out = call(
                MongoOperation.FIND,
                in(
                        "collection", "customers",
                        "filter", "{\"_id\": \"nope\"}",
                        "resultFormat", "SINGLE_DOCUMENT",
                        "allowEmpty", true));
        assertThat(out.get("result")).isNull();
        assertThat(out.get("count")).isEqualTo(0);

        assertThatThrownBy(() -> call(
                        MongoOperation.FIND,
                        in(
                                "collection", "customers",
                                "filter", "{\"_id\": \"nope\"}",
                                "resultFormat", "SINGLE_DOCUMENT",
                                "allowEmpty", true,
                                "emptyResultErrorCode", "NO_CUSTOMER")))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("NO_CUSTOMER"));
    }

    @Test
    void placeholdersAreBoundWithTheirTypes() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.FIND,
                in(
                        "collection",
                        "customers",
                        "filter",
                        "{\"age\": {\"$gt\": {\"$param\": \"minAge\"}}}",
                        "minAge",
                        30));

        assertThat(list(out.get("result"))).hasSize(2);
        Map<String, Object> viaMap = call(
                MongoOperation.FIND,
                in(
                        "collection", "customers",
                        "filter", "{\"name\": {\"$param\": \"who\"}}",
                        "parameters", Map.of("who", "Bob")));
        assertThat(list(viaMap.get("result"))).hasSize(1);
    }

    @Test
    void anIdReadFromAResultFindsTheDocumentThroughOid() {
        String id = (String) call(MongoOperation.INSERT, in("collection", "orders", "document", Map.of("n", 1)))
                .get("insertedId");

        Map<String, Object> out = call(
                MongoOperation.FIND,
                in(
                        "collection", "orders",
                        "filter", "{\"_id\": {\"$param\": \"id\"}}",
                        "id", Map.of("$oid", id),
                        "resultFormat", "SINGLE_DOCUMENT"));

        assertThat(((Map<?, ?>) out.get("result")).get("n")).isEqualTo(1);
    }

    @Test
    void aBoundStringIsNeverParsedAsAnOperator() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.FIND,
                in(
                        "collection", "customers",
                        "filter", "{\"name\": {\"$param\": \"who\"}}",
                        "who", "{\"$ne\": null}"));

        assertThat(list(out.get("result"))).isEmpty();
    }

    @Test
    void aBoundMapWithOperatorKeysIsRejected() {
        seedCustomers();

        assertThatThrownBy(() -> call(
                        MongoOperation.FIND,
                        in(
                                "collection", "customers",
                                "filter", "{\"name\": {\"$param\": \"who\"}}",
                                "who", Map.of("$ne", "x"))))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'$ne'");
    }

    @Test
    void aMissingPlaceholderValueFails() {
        assertThatThrownBy(() -> call(
                        MongoOperation.FIND,
                        in("collection", "customers", "filter", "{\"name\": {\"$param\": \"who\"}}")))
                .hasMessageContaining("\"who\"");
    }

    @Test
    void anInputThatTheOperationDoesNotReadFails() {
        assertThatThrownBy(() -> call(MongoOperation.FIND, in("collection", "customers", "upsert", true)))
                .hasMessageContaining("'upsert' is not used by mongodb-find");
    }

    @Test
    void jsonResultIsASpinNode() {
        seedCustomers();

        Object result = call(
                        MongoOperation.FIND,
                        in(
                                "collection",
                                "customers",
                                "resultFormat",
                                "SINGLE_DOCUMENT",
                                "filter",
                                "{\"_id\":\"C-1\"}",
                                "resultAs",
                                "json"))
                .get("result");

        assertThat(result).isInstanceOf(SpinJsonNode.class);
        assertThat(((SpinJsonNode) result).prop("name").stringValue()).isEqualTo("Alice");
    }

    @Test
    void jsonResultWritesDecimalsAsStringsByDefault() {
        call(MongoOperation.INSERT, in("collection", "p", "document", in("_id", 1, "price", new BigDecimal("0.10"))));

        SpinJsonNode node = (SpinJsonNode)
                call(MongoOperation.FIND, in("collection", "p", "resultFormat", "SINGLE_DOCUMENT", "resultAs", "json"))
                        .get("result");

        assertThat(node.prop("price").stringValue()).isEqualTo("0.10");
    }

    @Test
    void invalidJsonFails() {
        assertThatThrownBy(() -> call(MongoOperation.FIND, in("collection", "c", "filter", "{not json")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'filter' is not valid MongoDB JSON");
    }

    /** Operations on a connection that allows server-side JavaScript and write stages. */
    private Map<String, Object> callPermissive(MongoOperation operation, Map<String, Object> inputs) {
        MongoConnectionProperties properties = new MongoConnectionProperties();
        properties.setUri(mongo.getConnectionString());
        properties.setDatabase(DB);
        properties.setAllowServerSideJavaScript(true);
        properties.setAllowWriteStages(true);
        try (MongoClientRegistry permissive = new MongoClientRegistry(Map.of("default", properties), Map.of())) {
            return new MongoOperations(permissive)
                    .execute(operation, inputs, MongoParameters.resolver(MongoParameters.placeholderValues(inputs)));
        }
    }

    @Test
    void aSlowOperationHitsTheTimeout() {
        seedCustomers();

        assertThatThrownBy(() -> callPermissive(
                        MongoOperation.FIND,
                        in("collection", "customers", "filter", "{\"$where\": \"sleep(5000) || true\"}", "timeout", 1)))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("mongodb-find")
                .hasCauseInstanceOf(com.mongodb.MongoOperationTimeoutException.class);
    }

    // ------------------------------------------------------------------ server-side JavaScript, write stages

    @Test
    void serverSideJavaScriptIsRejectedByDefaultInEveryJsonInput() {
        seedCustomers();
        String where = "{\"$where\": \"sleep(10) || true\"}";
        String function = "{\"$function\": {\"body\": \"function() { return 1; }\", \"args\": [], \"lang\": \"js\"}}";
        String accumulator = "{\"$accumulator\": {\"init\": \"function() { return 0; }\", \"accumulate\":"
                + " \"function(s) { return s; }\", \"accumulateArgs\": [], \"merge\": \"function(a) { return a; }\","
                + " \"lang\": \"js\"}}";

        for (MongoOperation operation : List.of(MongoOperation.FIND, MongoOperation.COUNT)) {
            assertThatThrownBy(() -> call(operation, in("collection", "customers", "filter", where)))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("'filter' uses '$where'")
                    .hasMessageContaining("allow-server-side-javascript");
        }
        assertThatThrownBy(() -> call(
                        MongoOperation.FIND,
                        in("collection", "customers", "filter", "{}", "projection", "{\"x\": " + function + "}")))
                .hasMessageContaining("'projection' uses '$function'");
        assertThatThrownBy(() -> call(MongoOperation.DELETE, in("collection", "customers", "filter", where)))
                .hasMessageContaining("'filter' uses '$where'");
        assertThatThrownBy(() -> call(
                        MongoOperation.UPDATE,
                        in("collection", "customers", "filter", where, "update", "{\"$set\": {\"x\": 1}}")))
                .hasMessageContaining("'filter' uses '$where'");
        assertThatThrownBy(() -> call(
                        MongoOperation.UPDATE,
                        in(
                                "collection",
                                "customers",
                                "filter",
                                "{}",
                                "update",
                                "[{\"$set\": {\"x\": " + function + "}}]")))
                .hasMessageContaining("'update' uses '$function'");
        assertThatThrownBy(() -> call(
                        MongoOperation.UPDATE,
                        in(
                                "collection",
                                "customers",
                                "filter",
                                "{}",
                                "update",
                                "{\"$set\": {\"tags.$[t]\": 1}}",
                                "arrayFilters",
                                "[{\"t\": 1, " + where.substring(1) + "]")))
                .hasMessageContaining("'arrayFilters' uses '$where'");
        assertThatThrownBy(() -> call(
                        MongoOperation.AGGREGATE,
                        in("collection", "customers", "pipeline", "[{\"$addFields\": {\"x\": " + function + "}}]")))
                .hasMessageContaining("'pipeline' uses '$function'");
        assertThatThrownBy(() -> call(
                        MongoOperation.AGGREGATE,
                        in(
                                "collection",
                                "customers",
                                "pipeline",
                                "[{\"$group\": {\"_id\": 1, \"a\": " + accumulator + "}}]")))
                .hasMessageContaining("'pipeline' uses '$accumulator'");
        // a Map taken from a process variable is checked the same way
        assertThatThrownBy(() -> call(
                        MongoOperation.COUNT,
                        in("collection", "customers", "filter", Map.of("$where", "sleep(10) || true"))))
                .hasMessageContaining("'filter' uses '$where'");

        assertThat(collection("customers").countDocuments()).isEqualTo(3);
        assertThat(collection("customers").countDocuments(new Document("x", 1))).isZero();
    }

    @Test
    void serverSideJavaScriptRunsWhenTheConnectionAllowsIt() {
        seedCustomers();

        // $where is not allowed in count (it runs as an aggregation), so use find
        Map<String, Object> out = callPermissive(
                MongoOperation.FIND,
                in("collection", "customers", "filter", "{\"$where\": \"this.age > 30\"}", "sort", "{\"_id\": 1}"));

        assertThat(list(out.get("result"))).extracting(c -> c.get("_id")).containsExactly("C-1", "C-3");
    }

    @Test
    void outAndMergeStagesAreRejectedByDefaultAndWriteWhenAllowed() {
        seedCustomers();

        for (String stage : List.of("{\"$out\": \"copy\"}", "{\"$merge\": {\"into\": \"copy\"}}")) {
            assertThatThrownBy(() -> call(
                            MongoOperation.AGGREGATE, in("collection", "customers", "pipeline", "[" + stage + "]")))
                    .isInstanceOf(MongoConnectorException.class)
                    .hasMessageContaining("allow-write-stages");
        }
        assertThat(raw.getDatabase(DB).listCollectionNames()).doesNotContain("copy");

        callPermissive(
                MongoOperation.AGGREGATE,
                in("collection", "customers", "pipeline", "[{\"$out\": \"copy\"}]", "allowEmpty", true));

        assertThat(collection("copy").countDocuments()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ a null filter is not "everything"

    @Test
    void aFilterThatIsPresentButNullFailsInsteadOfMatchingEverything() {
        seedCustomers();
        Map<String, Object> find = in("collection", "customers");
        find.put("filter", null);
        Map<String, Object> count = in("collection", "customers");
        count.put("filter", null);

        assertThatThrownBy(() -> call(MongoOperation.FIND, find))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'filter' is set but null");
        assertThatThrownBy(() -> call(MongoOperation.COUNT, count))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("'filter' is set but null");

        // an absent filter and an explicit {} still match everything
        assertThat(call(MongoOperation.COUNT, in("collection", "customers")).get("count"))
                .isEqualTo(3L);
        assertThat(call(MongoOperation.COUNT, in("collection", "customers", "filter", "{}"))
                        .get("count"))
                .isEqualTo(3L);
    }

    // ------------------------------------------------------------------ bound text that MongoDB reads as a field path

    @Test
    void aBoundTextThatLooksLikeAFieldPathCannotWidenAnAggregationExpression() {
        collection("accounts")
                .insertMany(List.of(
                        new Document("_id", 1).append("owner", "alice"),
                        new Document("_id", 2).append("owner", "bob")));
        String matchOwner = "[{\"$match\": {\"$expr\": {\"$eq\": [\"$owner\", {\"$param\": \"user\"}]}}}]";

        assertThat(list(call(
                                MongoOperation.AGGREGATE,
                                in("collection", "accounts", "pipeline", matchOwner, "user", "alice"))
                        .get("result")))
                .hasSize(1);
        assertThatThrownBy(() -> call(
                        MongoOperation.AGGREGATE,
                        in("collection", "accounts", "pipeline", matchOwner, "user", "$owner")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("field path")
                .hasMessageContaining("$literal");
        assertThatThrownBy(() -> call(
                        MongoOperation.COUNT,
                        in(
                                "collection",
                                "accounts",
                                "filter",
                                "{\"$expr\": {\"$eq\": [\"$owner\", {\"$param\": \"user\"}]}}",
                                "user",
                                "$owner")))
                .hasMessageContaining("field path");
        assertThatThrownBy(() -> call(
                        MongoOperation.UPDATE,
                        in(
                                "collection",
                                "accounts",
                                "filter",
                                "{}",
                                "update",
                                "[{\"$set\": {\"copy\": {\"$param\": \"v\"}}}]",
                                "v",
                                "$owner")))
                .hasMessageContaining("field path");

        // $literal binds the text as a plain value: it equals no owner, so nothing matches (and nothing widens)
        String literal = "[{\"$match\": {\"$expr\": {\"$eq\": [\"$owner\", {\"$literal\": {\"$param\": \"user\"}}]}}}]";
        assertThat(list(call(
                                MongoOperation.AGGREGATE,
                                in("collection", "accounts", "pipeline", literal, "user", "$owner", "allowEmpty", true))
                        .get("result")))
                .isEmpty();
        // a plain comparison value in $match outside $expr is data, whatever it looks like
        collection("accounts").insertOne(new Document("_id", 3).append("owner", "$owner"));
        assertThat(call(
                                MongoOperation.COUNT,
                                in(
                                        "collection",
                                        "accounts",
                                        "filter",
                                        "{\"owner\": {\"$param\": \"user\"}}",
                                        "user",
                                        "$owner"))
                        .get("count"))
                .isEqualTo(1L);
    }

    // ------------------------------------------------------------------ update

    @Test
    void updateOneChangesTheFirstMatch() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.UPDATE,
                in(
                        "collection",
                        "customers",
                        "filter",
                        "{\"age\": {\"$gt\": 20}}",
                        "update",
                        "{\"$set\": {\"vip\": true}}"));

        assertThat(out.get("matchedCount")).isEqualTo(1L);
        assertThat(out.get("modifiedCount")).isEqualTo(1L);
        assertThat(out.get("upsertedId")).isNull();
        assertThat(collection("customers").countDocuments(new Document("vip", true)))
                .isEqualTo(1);
    }

    @Test
    void updateManyChangesAllMatches() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.UPDATE,
                in(
                        "collection",
                        "customers",
                        "filter",
                        "{}",
                        "many",
                        true,
                        "update",
                        Map.of("$inc", Map.of("age", 1))));

        assertThat(out.get("matchedCount")).isEqualTo(3L);
        assertThat(out.get("modifiedCount")).isEqualTo(3L);
        assertThat(collection("customers")
                        .find(new Document("_id", "C-2"))
                        .first()
                        .getInteger("age"))
                .isEqualTo(26);
    }

    @Test
    void upsertInsertsWhenNothingMatches() {
        Map<String, Object> out = call(
                MongoOperation.UPDATE,
                in(
                        "collection", "stats",
                        "filter", "{\"_id\": \"daily\"}",
                        "update", "{\"$inc\": {\"n\": 1}}",
                        "upsert", true));

        assertThat(out.get("matchedCount")).isEqualTo(0L);
        assertThat(out.get("upsertedId")).isEqualTo("daily");
        assertThat(collection("stats").find().first().getInteger("n")).isEqualTo(1);
    }

    @Test
    void withoutUpsertNothingIsInsertedAndNothingMatches() {
        Map<String, Object> out = call(
                MongoOperation.UPDATE,
                in("collection", "stats", "filter", "{\"_id\": \"x\"}", "update", "{\"$set\": {\"n\": 1}}"));

        assertThat(out.get("matchedCount")).isEqualTo(0L);
        assertThat(out.get("modifiedCount")).isEqualTo(0L);
        assertThat(collection("stats").countDocuments()).isZero();
    }

    @Test
    void anAggregationPipelineCanBeTheUpdate() {
        seedCustomers();

        call(
                MongoOperation.UPDATE,
                in(
                        "collection", "customers",
                        "filter", "{\"_id\": \"C-1\"}",
                        "update", "[{\"$set\": {\"label\": {\"$concat\": [\"$name\", \"!\"]}}}]"));

        assertThat(collection("customers")
                        .find(new Document("_id", "C-1"))
                        .first()
                        .getString("label"))
                .isEqualTo("Alice!");
    }

    @Test
    void arrayFiltersAddressElements() {
        call(
                MongoOperation.INSERT,
                in(
                        "collection",
                        "carts",
                        "document",
                        "{\"_id\": 1, \"items\": [{\"sku\": \"a\", \"q\": 1}, {\"sku\": \"b\", \"q\": 1}]}"));

        call(
                MongoOperation.UPDATE,
                in(
                        "collection", "carts",
                        "filter", "{\"_id\": 1}",
                        "update", "{\"$set\": {\"items.$[i].q\": 5}}",
                        "arrayFilters", "[{\"i.sku\": \"b\"}]"));

        List<?> items = collection("carts").find().first().getList("items", Document.class);
        assertThat(((Document) items.get(0)).getInteger("q")).isEqualTo(1);
        assertThat(((Document) items.get(1)).getInteger("q")).isEqualTo(5);
    }

    @Test
    void updateNeedsAFilterAndOperators() {
        assertThatThrownBy(() -> call(MongoOperation.UPDATE, in("collection", "c", "update", "{\"$set\": {\"a\": 1}}")))
                .hasMessageContaining("'filter' is required")
                .hasMessageContaining("{}");
        assertThatThrownBy(() -> call(MongoOperation.UPDATE, in("collection", "c", "filter", "{}")))
                .hasMessageContaining("'update' is required");
        assertThatThrownBy(() ->
                        call(MongoOperation.UPDATE, in("collection", "c", "filter", "{}", "update", "{\"a\": 1}")))
                .isInstanceOf(MongoConnectorException.class)
                .hasMessageContaining("rejected its input");
    }

    // ------------------------------------------------------------------ delete

    @Test
    void deleteOneRemovesOneDocument() {
        seedCustomers();

        Map<String, Object> out = call(MongoOperation.DELETE, in("collection", "customers", "filter", "{}"));

        assertThat(out.get("deletedCount")).isEqualTo(1L);
        assertThat(collection("customers").countDocuments()).isEqualTo(2);
    }

    @Test
    void deleteManyRemovesAllMatches() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.DELETE,
                in("collection", "customers", "filter", "{\"age\": {\"$lt\": 40}}", "many", true));

        assertThat(out.get("deletedCount")).isEqualTo(2L);
        assertThat(collection("customers").countDocuments()).isEqualTo(1);
    }

    @Test
    void deleteWithoutAFilterFailsInsteadOfDeletingEverything() {
        seedCustomers();

        assertThatThrownBy(() -> call(MongoOperation.DELETE, in("collection", "customers", "many", true)))
                .hasMessageContaining("'filter' is required");
        assertThat(collection("customers").countDocuments()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ aggregate / count

    @Test
    void aggregateGroupsDocuments() {
        call(
                MongoOperation.INSERT,
                in(
                        "collection",
                        "orders",
                        "documents",
                        List.of(
                                in("customer", "C-1", "total", new BigDecimal("10.50")),
                                in("customer", "C-1", "total", new BigDecimal("4.50")),
                                in("customer", "C-2", "total", new BigDecimal("7.00")))));

        Map<String, Object> out = call(
                MongoOperation.AGGREGATE,
                in(
                        "collection",
                        "orders",
                        "pipeline",
                        "[{\"$group\": {\"_id\": \"$customer\", \"sum\": {\"$sum\": \"$total\"}}},"
                                + " {\"$sort\": {\"_id\": 1}}]"));

        assertThat(list(out.get("result")))
                .containsExactly(
                        in("_id", "C-1", "sum", new BigDecimal("15.00")),
                        in("_id", "C-2", "sum", new BigDecimal("7.00")));
        assertThat(out.get("count")).isEqualTo(2);
    }

    @Test
    void aggregateAppliesPlaceholdersAndTheSameLimitRules() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.AGGREGATE,
                in(
                        "collection",
                        "customers",
                        "pipeline",
                        "[{\"$match\": {\"age\": {\"$gt\": {\"$param\": \"min\"}}}}, {\"$sort\": {\"_id\": 1}}]",
                        "min",
                        20,
                        "maxDocuments",
                        2,
                        "truncate",
                        true));

        assertThat(list(out.get("result"))).extracting(d -> d.get("_id")).containsExactly("C-1", "C-2");
        assertThat(out.get("truncated")).isEqualTo(true);
        assertThatThrownBy(() -> call(
                        MongoOperation.AGGREGATE,
                        in("collection", "customers", "pipeline", "[{\"$match\": {}}]", "maxDocuments", 2)))
                .hasMessageContaining("more than 2 documents");
        assertThat(call(
                                MongoOperation.AGGREGATE,
                                in(
                                        "collection", "customers",
                                        "pipeline", "[{\"$match\": {\"_id\": \"C-3\"}}]",
                                        "resultFormat", "SINGLE_DOCUMENT"))
                        .get("result"))
                .isEqualTo(in("_id", "C-3", "name", "Carol", "age", 47));
    }

    @Test
    void aggregateWithAMapListPipelineWorks() {
        seedCustomers();

        Map<String, Object> out = call(
                MongoOperation.AGGREGATE, in("collection", "customers", "pipeline", List.of(Map.of("$count", "n"))));

        assertThat(list(out.get("result"))).containsExactly(in("n", 3));
    }

    @Test
    void countCountsMatchingDocuments() {
        seedCustomers();

        assertThat(call(MongoOperation.COUNT, in("collection", "customers")).get("count"))
                .isEqualTo(3L);
        assertThat(call(MongoOperation.COUNT, in("collection", "customers", "filter", "{\"age\": {\"$gt\": 30}}"))
                        .get("count"))
                .isEqualTo(2L);
        assertThat(call(MongoOperation.COUNT, in("collection", "customers", "estimated", true))
                        .get("count"))
                .isEqualTo(3L);
        assertThatThrownBy(() ->
                        call(MongoOperation.COUNT, in("collection", "customers", "estimated", true, "filter", "{}")))
                .hasMessageContaining("cannot use a 'filter'");
    }

    // ------------------------------------------------------------------ configuration of a call

    @Test
    void aCallNeedsACollectionAndAKnownConnection() {
        assertThatThrownBy(() -> call(MongoOperation.COUNT, in())).hasMessageContaining("'collection' is required");
        assertThatThrownBy(() -> call(MongoOperation.COUNT, in("collection", "c", "connection", "other")))
                .hasMessageContaining("No MongoDB connection named 'other'");
    }

    @Test
    void aCallCanSelectAnotherDatabase() {
        call(MongoOperation.INSERT, in("collection", "c", "database", "archive", "document", "{\"_id\": 1}"));

        assertThat(raw.getDatabase("archive").getCollection("c").countDocuments())
                .isEqualTo(1);
        raw.getDatabase("archive").drop();
    }
}
