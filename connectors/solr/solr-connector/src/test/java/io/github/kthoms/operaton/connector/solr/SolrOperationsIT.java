/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import static io.github.kthoms.operaton.connector.solr.SolrSupport.COLLECTION;
import static io.github.kthoms.operaton.connector.solr.SolrSupport.OTHER;
import static io.github.kthoms.operaton.connector.solr.SolrSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.spin.json.SpinJsonNode;

/** Every operation and its inputs against a real Solr server. */
class SolrOperationsIT {

    static SolrClientRegistry registry;
    static SolrOperations operations;

    private String p;

    @BeforeAll
    static void connect() {
        SolrConnectionProperties small = SolrSupport.properties();
        small.setMaxRows(5);
        small.setDefaultRows(3);
        small.setMaxBatchSize(2);
        SolrConnectionProperties lazy = SolrSupport.properties();
        lazy.setCommit(CommitPolicy.NONE);
        SolrConnectionProperties within = SolrSupport.properties();
        within.setCommit(CommitPolicy.WITHIN);
        within.setCommitWithin(Duration.ofMillis(200));
        SolrConnectionProperties noCollection = SolrSupport.properties();
        noCollection.setCollection(null);
        Map<String, SolrConnectionProperties> connections = new LinkedHashMap<>();
        connections.put("default", SolrSupport.properties());
        connections.put("small", small);
        connections.put("lazy", lazy);
        connections.put("within", within);
        connections.put("noCollection", noCollection);
        SolrConnectionProperties restricted = SolrSupport.properties();
        restricted.setAllowedCollections(new LinkedHashSet<>(List.of(COLLECTION)));
        connections.put("restricted", restricted);
        registry = new SolrClientRegistry(connections);
        operations = new SolrOperations(registry);
    }

    @AfterAll
    static void close() {
        registry.close();
    }

    @BeforeEach
    void prefix() {
        p = SolrSupport.uniquePrefix();
    }

    private Map<String, Object> run(SolrOperation operation, Object... keysAndValues) {
        return operations.execute(operation, in(keysAndValues));
    }

    private void add(Object... documents) {
        run(SolrOperation.ADD, "documents", List.of(documents));
    }

    // ---- solr-add

    @Test
    void addsOneDocumentWithTypedValues() {
        Instant received = Instant.parse("2026-12-30T08:15:00Z");
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("id", p + "1");
        document.put("title_s", "Invoice 4711");
        document.put("pages_i", 3);
        document.put("size_l", 5_000_000_000L);
        document.put("amount_d", new BigDecimal("1234.50"));
        document.put("scanned_b", true);
        document.put("received_dt", OffsetDateTime.ofInstant(received, ZoneOffset.ofHours(2)));
        document.put("tags_ss", List.of("finance", "inbox"));

        Map<String, Object> out = run(SolrOperation.ADD, "document", document);

        assertThat(out).containsExactly(Map.entry("count", 1));
        SpinJsonNode stored = SolrSupport.document(COLLECTION, p + "1");
        assertThat(stored.prop("title_s").stringValue()).isEqualTo("Invoice 4711");
        assertThat(stored.prop("pages_i").numberValue().intValue()).isEqualTo(3);
        assertThat(stored.prop("size_l").numberValue().longValue()).isEqualTo(5_000_000_000L);
        assertThat(stored.prop("amount_d").numberValue().doubleValue()).isEqualTo(1234.5);
        assertThat(stored.prop("scanned_b").boolValue()).isTrue();
        assertThat(stored.prop("received_dt").stringValue()).isEqualTo("2026-12-30T08:15:00Z");
        assertThat(stored.prop("tags_ss").elements())
                .extracting(SpinJsonNode::stringValue)
                .containsExactly("finance", "inbox");
    }

    @Test
    void addsABatchAndReplacesADocumentWithTheSameId() {
        add(Map.of("id", p + "1", "status_s", "new"), Map.of("id", p + "2", "status_s", "new"));
        Map<String, Object> out = run(SolrOperation.ADD, "document", Map.of("id", p + "1", "status_s", "replaced"));

        assertThat(out).containsEntry("count", 1);
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(2);
        assertThat(SolrSupport.document(COLLECTION, p + "1").prop("status_s").stringValue())
                .isEqualTo("replaced");
    }

    @Test
    void addsChildDocuments() {
        Map<String, Object> parent = new LinkedHashMap<>();
        parent.put("id", p + "order");
        parent.put("type_s", "order");
        parent.put(
                "lines",
                List.of(Map.of("id", p + "line-1", "sku_s", "A-1"), Map.of("id", p + "line-2", "sku_s", "B-7")));

        run(SolrOperation.ADD, "document", parent);

        Map<String, Object> out =
                run(SolrOperation.QUERY, "query", "id:" + p + "order", "fields", "id,type_s,lines,[child]");
        @SuppressWarnings("unchecked")
        Map<String, Object> order = ((List<Map<String, Object>>) out.get("result")).get(0);
        assertThat(order).containsEntry("type_s", "order");
        assertThat((List<?>) order.get("lines")).hasSize(2);
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "* AND sku_s:*")).isEqualTo(2);
    }

    @Test
    void anInvalidDocumentFailsBeforeAnythingIsSent() {
        assertThatThrownBy(() -> run(SolrOperation.ADD, "document", Map.of("id", p + "1", "nested", Map.of("a", 1))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'document' field 'nested' is a map");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "document", Map.of("id", p + "1", "day", LocalDate.now())))
                .hasMessageContaining("without a zone");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "document", Map.of("id", p + "1", "x", new Object())))
                .hasMessageContaining("java.lang.Object")
                .hasMessageContaining("Solr cannot store");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "document", Map.of())).hasMessageContaining("has no fields");
        assertThatThrownBy(() -> run(SolrOperation.ADD))
                .hasMessageContaining("exactly one of 'document' or 'documents'");
        assertThatThrownBy(() ->
                        run(SolrOperation.ADD, "document", Map.of("id", "a"), "documents", List.of(Map.of("id", "b"))))
                .hasMessageContaining("exactly one of");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "documents", List.of()))
                .hasMessageContaining("'documents' is empty");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "documents", "not a list"))
                .hasMessageContaining("'documents' must be a list of maps");
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isZero();
    }

    @Test
    void aBatchOverTheLimitFails() {
        List<Map<String, Object>> three = List.of(Map.of("id", p + "1"), Map.of("id", p + "2"), Map.of("id", p + "3"));

        assertThatThrownBy(() -> run(SolrOperation.ADD, "connection", "small", "documents", three))
                .hasMessageContaining("3 documents, more than the max-batch-size (2) of connection 'small'");
        Map<String, Object> out = run(SolrOperation.ADD, "connection", "small", "documents", three.subList(0, 2));
        assertThat(out).containsEntry("count", 2);
    }

    @Test
    void solrRejectsAValueThatDoesNotFitTheField() {
        assertThatThrownBy(() -> run(SolrOperation.ADD, "document", Map.of("id", p + "1", "pages_i", "many")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-add on collection 'documents' (connection 'default') failed with HTTP 400")
                .hasMessageContaining("Error adding field 'pages_i' (value and reason hidden)")
                .satisfies(e ->
                        assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(400))
                // the document's value is neither in the message nor anywhere in the cause chain (ERR-7)
                .satisfies(e -> {
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("many");
                    }
                });
    }

    // ---- commit policies

    @Test
    void withCommitNoneAWriteIsVisibleOnlyAfterSolrsAutoCommit() {
        run(SolrOperation.ADD, "connection", "lazy", "document", Map.of("id", p + "1"));

        assertThat(SolrSupport.visibleCount(COLLECTION, "id:" + p + "1")).isZero();
        // the _default configset soft-commits every 3 s
        await().atMost(Duration.ofSeconds(15)).until(() -> SolrSupport.visibleCount(COLLECTION, "id:" + p + "1") == 1);
    }

    @Test
    void softAndHardCommitMakeTheWriteVisibleWhenTheCallReturns() {
        run(SolrOperation.ADD, "connection", "lazy", "commit", "soft", "document", Map.of("id", p + "soft"));
        assertThat(SolrSupport.visibleCount(COLLECTION, "id:" + p + "soft")).isEqualTo(1);

        run(SolrOperation.ADD, "connection", "lazy", "commit", "hard", "document", Map.of("id", p + "hard"));
        assertThat(SolrSupport.visibleCount(COLLECTION, "id:" + p + "hard")).isEqualTo(1);
    }

    @Test
    void commitWithinMakesTheWriteVisibleSoon() {
        run(SolrOperation.ADD, "connection", "within", "document", Map.of("id", p + "conn"));
        run(SolrOperation.ADD, "connection", "lazy", "commitWithin", 300, "document", Map.of("id", p + "call"));

        // an upper bound against a hang only: Solr schedules the commit, a cold runner may need seconds
        await().atMost(Duration.ofSeconds(15))
                .until(() -> SolrSupport.visibleCount(COLLECTION, "id:" + p + "conn") == 1
                        && SolrSupport.visibleCount(COLLECTION, "id:" + p + "call") == 1);
    }

    @Test
    void invalidCommitInputsFail() {
        assertThatThrownBy(() -> run(SolrOperation.ADD, "commit", "sometimes", "document", Map.of("id", p)))
                .hasMessageContaining("Unknown commit policy; supported");
        assertThatThrownBy(() ->
                        run(SolrOperation.ADD, "commit", "soft", "commitWithin", 100, "document", Map.of("id", p)))
                .hasMessageContaining("'commitWithin' is only used with commit 'within', not 'soft'");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "commitWithin", 0, "document", Map.of("id", p)))
                .hasMessageContaining("'commitWithin' must be between 1 and 86400000 ms, but is 0");
        assertThatThrownBy(() -> run(SolrOperation.ADD, "commitWithin", 86_400_001, "document", Map.of("id", p)))
                .hasMessageContaining("but is 86400001");
        assertThat(run(SolrOperation.ADD, "commitWithin", 86_400_000, "document", Map.of("id", p + "max")))
                .containsEntry("count", 1);
    }

    // ---- solr-atomic-update

    @Test
    void atomicUpdateChangesSingleFields() {
        add(Map.of("id", p + "1", "status_s", "new", "tags_ss", List.of("a", "b"), "views_i", 1, "note_s", "x"));

        run(
                SolrOperation.ATOMIC_UPDATE,
                "id",
                p + "1",
                "update",
                orderedMap(
                        "status_s", Map.of("set", "approved"),
                        "tags_ss", Map.of("add", "c"),
                        "views_i", Map.of("inc", 2),
                        "note_s", singletonNull("set")));

        SpinJsonNode stored = SolrSupport.document(COLLECTION, p + "1");
        assertThat(stored.prop("status_s").stringValue()).isEqualTo("approved");
        assertThat(stored.prop("tags_ss").elements())
                .extracting(SpinJsonNode::stringValue)
                .containsExactly("a", "b", "c");
        assertThat(stored.prop("views_i").numberValue().intValue()).isEqualTo(3);
        assertThat(stored.hasProp("note_s")).isFalse();

        run(
                SolrOperation.ATOMIC_UPDATE,
                "id",
                p + "1",
                "update",
                Map.of("tags_ss", Map.of("remove", "a"), "status_s", Map.of("add-distinct", "approved")));
        stored = SolrSupport.document(COLLECTION, p + "1");
        assertThat(stored.prop("tags_ss").elements())
                .extracting(SpinJsonNode::stringValue)
                .containsExactly("b", "c");
    }

    @Test
    void atomicRemoveRegexRemovesTheMatchingValues() {
        add(Map.of("id", p + "1", "tags_ss", List.of("draft-1", "final", "draft-22")));

        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("tags_ss", Map.of("removeregex", "draft-.*")));

        assertThat(SolrSupport.document(COLLECTION, p + "1").prop("tags_ss").elements())
                .extracting(SpinJsonNode::stringValue)
                .containsExactly("final");
    }

    @Test
    void childDocumentsDeeperThanTheLimitAreRefusedBeforeAnythingIsSent() {
        Map<String, Object> deepest = new LinkedHashMap<>(Map.of("id", p + "deepest"));
        Map<String, Object> top = deepest;
        for (int level = 33; level >= 1; level--) {
            top = new LinkedHashMap<>(Map.of("id", p + level, "child", List.of(top)));
        }
        Map<String, Object> tooDeep = top;

        assertThatThrownBy(() -> run(SolrOperation.ADD, "document", tooDeep))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("nests child documents deeper than 32 levels");
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isZero();
    }

    @Test
    void aCollectionOutsideAllowedCollectionsIsRefusedBeforeSolrIsCalled() {
        // OTHER exists on the server, so only allowed-collections can be what stops the call
        assertThatThrownBy(() -> run(
                        SolrOperation.ADD,
                        "connection",
                        "restricted",
                        "collection",
                        OTHER,
                        "document",
                        Map.of("id", p + "1")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessage(
                        "Collection 'archive' is not in allowed-collections [documents] of connection 'restricted'");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "connection", "restricted", "collection", OTHER))
                .hasMessageContaining("is not in allowed-collections");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "connection", "restricted", "collection", OTHER, "ids", "x"))
                .hasMessageContaining("is not in allowed-collections");
        assertThat(SolrSupport.count(OTHER, "id:" + p + "1")).isZero();

        run(SolrOperation.ADD, "connection", "restricted", "collection", COLLECTION, "document", Map.of("id", p + "1"));
        run(SolrOperation.ADD, "connection", "restricted", "document", Map.of("id", p + "2"));
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(2);
    }

    @Test
    void atomicUpdateWithAVersionIsOptimisticallyLocked() {
        add(Map.of("id", p + "1", "status_s", "new"));
        long version = SolrSupport.document(COLLECTION, p + "1")
                .prop("_version_")
                .numberValue()
                .longValue();

        run(
                SolrOperation.ATOMIC_UPDATE,
                "id",
                p + "1",
                "version",
                version,
                "update",
                Map.of("status_s", Map.of("set", "a")));

        assertThatThrownBy(() -> run(
                        SolrOperation.ATOMIC_UPDATE,
                        "id",
                        p + "1",
                        "version",
                        version,
                        "update",
                        Map.of("status_s", Map.of("set", "b"))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("failed with HTTP 409")
                .satisfies(e ->
                        assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(409));
        assertThat(SolrSupport.document(COLLECTION, p + "1").prop("status_s").stringValue())
                .isEqualTo("a");
    }

    @Test
    void atomicUpdateWithVersionOneRequiresAnExistingDocument() {
        assertThatThrownBy(() -> run(
                        SolrOperation.ATOMIC_UPDATE,
                        "id",
                        p + "missing",
                        "version",
                        1,
                        "update",
                        Map.of("status_s", Map.of("set", "x"))))
                .hasMessageContaining("HTTP 409");
        assertThat(SolrSupport.document(COLLECTION, p + "missing")).isNull();

        run(SolrOperation.ATOMIC_UPDATE, "id", p + "created", "update", Map.of("status_s", Map.of("set", "x")));
        assertThat(SolrSupport.document(COLLECTION, p + "created")
                        .prop("status_s")
                        .stringValue())
                .isEqualTo("x");
    }

    @Test
    void invalidAtomicUpdatesFailBeforeAnythingIsSent() {
        assertThatThrownBy(() -> run(SolrOperation.ATOMIC_UPDATE, "update", Map.of("a_s", Map.of("set", 1))))
                .hasMessageContaining("Input 'id' is required");
        assertThatThrownBy(() -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of()))
                .hasMessageContaining("'update' must be a non-empty map");
        assertThatThrownBy(() -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("a_s", "x")))
                .hasMessageContaining("'update' field 'a_s' must be a map with exactly one operation");
        assertThatThrownBy(
                        () -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("a_s", Map.of("replace", 1))))
                .hasMessageContaining("unknown operation 'replace'");
        assertThatThrownBy(() -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("id", Map.of("set", "y"))))
                .hasMessageContaining("it is the id field");
        assertThatThrownBy(
                        () -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("n_i", Map.of("inc", true))))
                .hasMessageContaining("operation 'inc' needs a number");
        assertThatThrownBy(() -> run(
                        SolrOperation.ATOMIC_UPDATE, "id", p, "version", 0, "update", Map.of("a_s", Map.of("set", 1))))
                .hasMessageContaining("'version' must not be 0");
        assertThat(SolrSupport.document(COLLECTION, p)).isNull();
    }

    @Test
    void addDistinctAddAndIncChangeTheValuesAsDocumented() {
        add(Map.of("id", p + "1", "tags_ss", List.of("a", "b"), "views_i", 5, "price_d", 1.5, "score_f", 2.5));

        // add-distinct: an existing value is not duplicated, a new one is appended
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("tags_ss", Map.of("add-distinct", "b")));
        assertThat(tags(p + "1")).containsExactly("a", "b");
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("tags_ss", Map.of("add-distinct", "z")));
        assertThat(tags(p + "1")).containsExactly("a", "b", "z");
        run(
                SolrOperation.ATOMIC_UPDATE,
                "id",
                p + "1",
                "update",
                Map.of("tags_ss", Map.of("add-distinct", List.of("a", "n"))));
        assertThat(tags(p + "1")).containsExactly("a", "b", "z", "n");

        // add with a list appends every element, duplicates included
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("tags_ss", Map.of("add", List.of("x", "a"))));
        assertThat(tags(p + "1")).containsExactly("a", "b", "z", "n", "x", "a");

        // inc: negative, decimal and a number given as text
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("views_i", Map.of("inc", -2)));
        assertThat(number(p + "1", "views_i")).isEqualTo(3.0);
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("price_d", Map.of("inc", -0.25)));
        assertThat(number(p + "1", "price_d")).isEqualTo(1.25);
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("score_f", Map.of("inc", -0.5)));
        assertThat(number(p + "1", "score_f")).isEqualTo(2.0);
        run(SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("views_i", Map.of("inc", "5")));
        assertThat(number(p + "1", "views_i")).isEqualTo(8.0);
    }

    @Test
    void incWithTextThatIsNoNumberFailsWithoutEchoingItAndChangesNothing() {
        add(Map.of("id", p + "1", "views_i", 5));
        String secret = "notanumber-" + p;

        assertThatThrownBy(() -> run(
                        SolrOperation.ATOMIC_UPDATE, "id", p + "1", "update", Map.of("views_i", Map.of("inc", secret))))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-atomic-update on collection 'documents' (connection 'default') failed")
                .satisfies(e -> {
                    assertThat(((SolrConnectorException) e).getStatus()).isGreaterThanOrEqualTo(400);
                    assertNoSecret(e, secret);
                });
        assertThat(number(p + "1", "views_i")).isEqualTo(5.0);
    }

    private List<String> tags(String id) {
        return SolrSupport.document(COLLECTION, id).prop("tags_ss").elements().stream()
                .map(SpinJsonNode::stringValue)
                .toList();
    }

    private double number(String id, String field) {
        return SolrSupport.document(COLLECTION, id).prop(field).numberValue().doubleValue();
    }

    @Test
    void atomicUpdatesWithAWrongShapeFailBeforeAnythingIsSent() {
        assertThatThrownBy(
                        () -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("a_s", singletonNull("add"))))
                .hasMessage("'update' field 'a_s' operation 'add' needs a value");
        assertThatThrownBy(
                        () -> run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("n_i", singletonNull("inc"))))
                .hasMessage("'update' field 'n_i' operation 'inc' needs a value");
        assertThatThrownBy(() -> run(
                        SolrOperation.ATOMIC_UPDATE,
                        "id",
                        p,
                        "update",
                        Map.of("tags_ss", Map.of("add", List.of(List.of("nested"))))))
                .hasMessageContaining("'update' field 'tags_ss' is a list that contains a ");
        assertThatThrownBy(() -> run(
                        SolrOperation.ATOMIC_UPDATE,
                        "id",
                        p,
                        "update",
                        Map.of("tags_ss", Map.of("set", List.of("a", Map.of("k", "v"))))))
                .hasMessageContaining("'update' field 'tags_ss' is a list that contains a ");
        assertThatThrownBy(() ->
                        run(SolrOperation.ATOMIC_UPDATE, "id", p, "update", Map.of("_version_", Map.of("set", 5))))
                .hasMessage("'update' field '_version_' cannot be updated; give 'version' instead");
        assertThatThrownBy(() ->
                        run(SolrOperation.ADD, "document", Map.of("id", p, "tags_ss", List.of("a", List.of("nested")))))
                .hasMessageContaining("'document' field 'tags_ss' is a list that contains a ");
        assertThat(SolrSupport.document(COLLECTION, p)).isNull();
    }

    @Test
    void ofManyWritersWithTheSameVersionExactlyOneWins() throws Exception {
        add(Map.of("id", p + "1", "status_s", "new"));
        long version = SolrSupport.document(COLLECTION, p + "1")
                .prop("_version_")
                .numberValue()
                .longValue();
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CyclicBarrier together = new CyclicBarrier(writers);
        try {
            List<Future<String>> outcomes = new ArrayList<>();
            for (int i = 0; i < writers; i++) {
                int writer = i;
                outcomes.add(pool.submit(() -> {
                    together.await(30, TimeUnit.SECONDS);
                    try {
                        run(
                                SolrOperation.ATOMIC_UPDATE,
                                "id",
                                p + "1",
                                "version",
                                version,
                                "update",
                                Map.of("status_s", Map.of("set", "writer-" + writer)));
                        return writer + ":ok";
                    } catch (SolrConnectorException e) {
                        return writer + ":" + e.getStatus();
                    }
                }));
            }
            List<String> results = new ArrayList<>();
            for (Future<String> outcome : outcomes) {
                results.add(outcome.get(60, TimeUnit.SECONDS));
            }

            List<String> winners =
                    results.stream().filter(r -> r.endsWith(":ok")).toList();
            assertThat(winners).hasSize(1);
            assertThat(results.stream().filter(r -> r.endsWith(":409")).count()).isEqualTo(writers - 1);
            String winner = winners.get(0).substring(0, winners.get(0).indexOf(':'));
            assertThat(SolrSupport.document(COLLECTION, p + "1")
                            .prop("status_s")
                            .stringValue())
                    .isEqualTo("writer-" + winner);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- solr-delete

    @Test
    void deletesByIds() {
        add(Map.of("id", p + "1"), Map.of("id", p + "2"));
        run(SolrOperation.ADD, "document", Map.of("id", p + "3"));

        run(SolrOperation.DELETE, "ids", List.of(p + "1", p + "2"));
        run(SolrOperation.DELETE, "ids", p + "unknown");

        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(1);
    }

    @Test
    void idsThatAreNeitherTextNorNumberNorListAreRefused() {
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", new String[] {p + "1"}))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'ids' must be a text, a number or a list of ids");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", Map.of("id", p + "1")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'ids' must be a text, a number or a list of ids");
    }

    @Test
    void aFacetQueryWithAKeyIsRefusedBeforeSolrIsCalled() {
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "facetQueries", "{!key=cheap}pages_i:[0 TO 10]"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'facetQueries' does not support the local parameter 'key'");
        assertThatThrownBy(() -> run(
                        SolrOperation.QUERY, "facetQueries", List.of("pages_i:[0 TO 10]", " {!term f=b_s key = k}x")))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("facet query 2");
    }

    @Test
    void deletesByQueryWithBoundParameters() {
        add(Map.of("id", p + "1", "owner_s", p + "alice"), Map.of("id", p + "2", "owner_s", p + "bob"));

        run(
                SolrOperation.DELETE,
                "query",
                "{!term f=owner_s v=$p_owner}",
                "parameters",
                Map.of("p_owner", p + "alice"));

        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(1);
        assertThat(SolrSupport.document(COLLECTION, p + "2")).isNotNull();
    }

    @Test
    void invalidDeletesFail() {
        assertThatThrownBy(() -> run(SolrOperation.DELETE)).hasMessageContaining("exactly one of 'ids' or 'query'");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", List.of(p), "query", "*:*"))
                .hasMessageContaining("exactly one of 'ids' or 'query'");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", List.of(p, " ")))
                .hasMessageContaining("'ids' contains an empty id");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", List.of())).hasMessageContaining("'ids' is empty");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", p, "parameters", Map.of("a", "b")))
                .hasMessageContaining("'parameters' is only used with 'query'");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "connection", "small", "ids", List.of("a", "b", "c")))
                .hasMessageContaining("'ids' has 3 ids, more than the max-batch-size (2)");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "query", "*:*", "parameters", Map.of("commit", "true")))
                .hasMessageContaining("Parameter name 'commit' is not allowed");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "query", "{!term f=owner_s v=$p_owner}"))
                .hasMessageContaining("'query' references $p_owner but 'parameters' has no entry 'p_owner'");
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "query", "owner_s:(unbalanced"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-delete on collection 'documents' (connection 'default') failed with HTTP 400");
    }

    @Test
    void aDeleteWithoutAUsableQueryOrIdsFailsAndDeletesNothing() {
        add(Map.of("id", p + "1"), Map.of("id", p + "2"));
        List<Object> blanks = new ArrayList<>();
        blanks.add("");
        blanks.add("   ");
        blanks.add("\t\n ");
        blanks.add(null);

        for (Object blank : blanks) {
            // a blank or missing query is never a match-all
            assertThatThrownBy(() -> run(SolrOperation.DELETE, "query", blank))
                    .as("query " + (blank == null ? "null" : "'" + ((String) blank).strip() + "'"))
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("'query'");
            assertThatThrownBy(() -> run(SolrOperation.DELETE, "query", blank, "parameters", Map.of("p_a", "b")))
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("'query'");
            // blank ids delete nothing either
            assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", blank))
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("'ids'");
        }
        for (Object emptyIds : List.of(List.of(""), List.of(" ", "\t"), List.of())) {
            assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", emptyIds))
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("'ids'");
        }
        List<String> withNull = new ArrayList<>();
        withNull.add(p + "1");
        withNull.add(null);
        assertThatThrownBy(() -> run(SolrOperation.DELETE, "ids", withNull))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("'ids' contains an empty id");

        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(2);
    }

    @Test
    void theConnectorRefusesABlankDeleteQueryAsWell() {
        add(Map.of("id", p + "1"), Map.of("id", p + "2"));
        SolrConnectors.setShared(operations);
        try {
            for (String blank : new String[] {"", "   ", null}) {
                ConnectorRequest<?> request =
                        Connectors.getConnector("solr-delete").createRequest();
                request.setRequestParameter("query", blank);
                assertThatThrownBy(request::execute)
                        .isInstanceOf(SolrConnectorException.class)
                        .hasMessageContaining("'query'");
            }
        } finally {
            SolrConnectors.clearShared(operations);
        }

        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(2);
    }

    @Test
    void aDeleteByQueryRemovesOnlyWhatMatches() {
        add(Map.of("id", p + "1"), Map.of("id", p + "2"));
        String other = SolrSupport.uniquePrefix();
        add(Map.of("id", other + "1"));

        run(SolrOperation.DELETE, "query", "id:" + p + "*");

        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isZero();
        assertThat(SolrSupport.count(COLLECTION, "id:" + other + "1")).isEqualTo(1);
        run(SolrOperation.DELETE, "ids", other + "1");
    }

    @Test
    void anExplicitMatchAllQueryIsTheWayToEmptyACollection() {
        // the archive collection is used by no other test than this class, which only counts by prefix
        run(SolrOperation.ADD, "collection", OTHER, "documents", List.of(Map.of("id", p + "1"), Map.of("id", p + "2")));
        assertThat(SolrSupport.count(OTHER, "*:*")).isGreaterThanOrEqualTo(2);

        run(SolrOperation.DELETE, "collection", OTHER, "query", "*:*");

        assertThat(SolrSupport.count(OTHER, "*:*")).isZero();
    }

    @Test
    void hostileIdsRoundTripThroughEveryOperationAndDeleteExactlyOneDocument() {
        List<String> ids = List.of(p + "a\"b", p + "a b", p + "a:b", p + "日本", p + "back\\slash", p + "*", "*");
        String canary = p + "canary";
        try {
            add(Map.of("id", canary, "tag_s", p));
            for (String id : ids) {
                run(SolrOperation.ADD, "document", Map.of("id", id, "tag_s", p));
            }

            for (String id : ids) {
                assertThat(byId(id).get("numFound")).as(id).isEqualTo(1L);
                run(SolrOperation.ATOMIC_UPDATE, "id", id, "update", Map.of("status_s", Map.of("set", "updated")));
                assertThat(resultOf(byId(id))).as(id).containsExactly(Map.of("id", id, "status_s", "updated"));
            }

            long remaining = ids.size() + 1;
            assertThat(taggedCount()).isEqualTo(remaining);
            for (String id : ids) {
                run(SolrOperation.DELETE, "ids", List.of(id));
                remaining--;
                // exactly the one document is gone: "*" is an id, not a pattern, and the canary stays
                assertThat(byId(id).get("numFound")).as(id).isEqualTo(0L);
                assertThat(taggedCount()).as("after deleting " + id).isEqualTo(remaining);
                assertThat(byId(canary).get("numFound")).isEqualTo(1L);
            }
        } finally {
            run(SolrOperation.DELETE, "ids", List.of("*", canary));
        }
    }

    private Map<String, Object> byId(String id) {
        return run(
                SolrOperation.QUERY,
                "query",
                "{!term f=id v=$p_id}",
                "parameters",
                Map.of("p_id", id),
                "fields",
                "id,status_s");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> resultOf(Map<String, Object> out) {
        return (List<Map<String, Object>>) out.get("result");
    }

    private long taggedCount() {
        return (Long) run(
                        SolrOperation.QUERY,
                        "query",
                        "{!term f=tag_s v=$p_tag}",
                        "parameters",
                        Map.of("p_tag", p),
                        "rows",
                        0)
                .get("numFound");
    }

    // ---- solr-query

    private void addInvoices() {
        add(
                Map.of("id", p + "1", "kind_s", "invoice", "amount_i", 100, "owner_s", p + "alice"),
                Map.of("id", p + "2", "kind_s", "invoice", "amount_i", 250, "owner_s", p + "bob"));
        add(
                Map.of("id", p + "3", "kind_s", "receipt", "amount_i", 50, "owner_s", p + "alice"),
                Map.of("id", p + "4", "kind_s", "contract", "amount_i", 900, "owner_s", p + "carol"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void queriesWithFiltersFieldsSortAndPaging() {
        addInvoices();

        Map<String, Object> out = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "*",
                "filterQueries",
                List.of("kind_s:(invoice OR receipt)", "amount_i:[60 TO *]"),
                "fields",
                List.of("id", "amount_i"),
                "sort",
                "amount_i desc",
                "start",
                0,
                "rows",
                1);

        assertThat(out.get("numFound")).isEqualTo(2L);
        assertThat(out.get("count")).isEqualTo(1);
        List<Map<String, Object>> result = (List<Map<String, Object>>) out.get("result");
        assertThat(result).containsExactly(Map.of("id", p + "2", "amount_i", 250));
        assertThat(out.get("facets")).isNull();
        assertThat(out.get("facetQueryCounts")).isNull();

        Map<String, Object> page2 = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "*",
                "filterQueries",
                "kind_s:invoice",
                "fields",
                "id",
                "sort",
                "amount_i desc",
                "start",
                1,
                "rows",
                1);
        assertThat((List<Map<String, Object>>) page2.get("result")).containsExactly(Map.of("id", p + "1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void processValuesReachTheQueryAsBoundParameters() {
        addInvoices();
        String hostile = p + "alice\" OR *:*";

        Map<String, Object> none = run(
                SolrOperation.QUERY, "query", "{!term f=owner_s v=$p_owner}", "parameters", Map.of("p_owner", hostile));
        assertThat(none.get("numFound")).isEqualTo(0L);

        Map<String, Object> alice = run(
                SolrOperation.QUERY,
                "query",
                "{!term f=owner_s v=$p_owner}",
                "filterQueries",
                "{!terms f=kind_s v=$p_kinds}",
                "parameters",
                Map.of("p_owner", p + "alice", "p_kinds", "invoice,receipt"),
                "fields",
                "id",
                "sort",
                "id asc");
        assertThat((List<Map<String, Object>>) alice.get("result"))
                .containsExactly(Map.of("id", p + "1"), Map.of("id", p + "3"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void queriesWithFacets() {
        addInvoices();

        Map<String, Object> out = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "*",
                "rows",
                0,
                "facetFields",
                "kind_s,owner_s",
                "facetQueries",
                List.of("amount_i:[* TO 99]", "amount_i:[100 TO *]"),
                "facetLimit",
                2);

        Map<String, Map<String, Long>> facets = (Map<String, Map<String, Long>>) out.get("facets");
        assertThat(facets.keySet()).containsExactly("kind_s", "owner_s");
        assertThat(facets.get("kind_s")).containsExactly(Map.entry("invoice", 2L), Map.entry("contract", 1L));
        assertThat(facets.get("owner_s")).hasSize(2).containsEntry(p + "alice", 2L);
        assertThat((Map<String, Long>) out.get("facetQueryCounts"))
                .containsExactly(Map.entry("amount_i:[* TO 99]", 1L), Map.entry("amount_i:[100 TO *]", 3L));
        assertThat(out.get("count")).isEqualTo(0);
        assertThat((List<?>) out.get("result")).isEmpty();

        Map<String, Object> withZero = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "1",
                "rows",
                0,
                "facetFields",
                List.of("kind_s"),
                "facetMinCount",
                0,
                "facetLimit",
                1000);
        assertThat(((Map<String, Map<String, Long>>) withZero.get("facets")).get("kind_s"))
                .containsEntry("invoice", 1L)
                .containsEntry("contract", 0L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsDatesAsIsoTextAndMultiValuedFieldsAsLists() {
        add(Map.of(
                "id",
                p + "1",
                "received_dt",
                Instant.parse("2026-12-30T08:15:00Z"),
                "tags_ss",
                List.of("a", "b"),
                "price_d",
                9.5,
                "binary_bin",
                new byte[] {1, 2, 3}));

        Map<String, Object> out =
                run(SolrOperation.QUERY, "query", "id:" + p + "1", "fields", "id,received_dt,tags_ss,price_d");

        Map<String, Object> doc = ((List<Map<String, Object>>) out.get("result")).get(0);
        assertThat(doc)
                .containsEntry("received_dt", "2026-12-30T08:15:00Z")
                .containsEntry("tags_ss", List.of("a", "b"))
                .containsEntry("price_d", 9.5);
    }

    @Test
    void singleDocumentFormat() {
        addInvoices();

        Map<String, Object> one = run(
                SolrOperation.QUERY, "query", "id:" + p + "2", "resultFormat", "singleDocument", "fields", "id,kind_s");
        assertThat(one.get("result")).isEqualTo(Map.of("id", p + "2", "kind_s", "invoice"));
        assertThat(one.get("numFound")).isEqualTo(1L);

        Map<String, Object> none = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "none",
                "resultFormat",
                "single-document",
                "allowEmpty",
                true);
        assertThat(none.get("result")).isNull();
        assertThat(none.get("count")).isEqualTo(0);

        assertThatThrownBy(
                        () -> run(SolrOperation.QUERY, "query", "id:" + p + "none", "resultFormat", "singleDocument"))
                .hasMessageContaining("matched no document")
                .hasMessageContaining("set allowEmpty");
        assertThatThrownBy(() -> run(
                        SolrOperation.QUERY,
                        "query",
                        "kind_s:invoice AND id:" + p + "*",
                        "resultFormat",
                        "singleDocument"))
                .hasMessageContaining("matched 2 documents");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "resultFormat", "singleDocument", "rows", 1))
                .hasMessageContaining("'rows' and 'start' are not used with resultFormat singleDocument");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "allowEmpty", true))
                .hasMessageContaining("'allowEmpty' is only used with resultFormat singleDocument");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "resultFormat", "table"))
                .hasMessageContaining("Unknown resultFormat; supported");
    }

    @Test
    void resultAsJsonReturnsSpinJson() {
        addInvoices();

        Map<String, Object> out = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "*",
                "fields",
                "id",
                "sort",
                "id asc",
                "rows",
                2,
                "facetFields",
                "kind_s",
                "resultAs",
                "json");

        assertThat(out.get("result")).isInstanceOf(SpinJsonNode.class);
        SpinJsonNode result = (SpinJsonNode) out.get("result");
        assertThat(result.elements()).hasSize(2);
        assertThat(result.elements().get(0).prop("id").stringValue()).isEqualTo(p + "1");
        assertThat(((SpinJsonNode) out.get("facets"))
                        .prop("kind_s")
                        .prop("invoice")
                        .numberValue()
                        .longValue())
                .isEqualTo(2L);
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "resultAs", "xml"))
                .hasMessageContaining("'resultAs' must be native or json");
    }

    @Test
    void rowsAreBoundedByTheConnection() {
        for (int i = 0; i < 2; i++) {
            run(
                    SolrOperation.ADD,
                    "connection",
                    "small",
                    "documents",
                    List.of(Map.of("id", p + i + "a"), Map.of("id", p + i + "b")));
        }

        Map<String, Object> byDefault = run(SolrOperation.QUERY, "connection", "small", "query", "id:" + p + "*");
        assertThat(byDefault.get("count")).isEqualTo(3);
        assertThat(byDefault.get("numFound")).isEqualTo(4L);
        assertThat(run(SolrOperation.QUERY, "connection", "small", "query", "id:" + p + "*", "rows", 5)
                        .get("count"))
                .isEqualTo(4);
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "connection", "small", "rows", 6))
                .hasMessageContaining("'rows' must be between 0 and the max-rows (5) of connection 'small', but is 6");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "rows", -1))
                .hasMessageContaining("'rows' must be between 0 and");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "filterQueries", List.of("a_s:x", "{!term f=b_s v=$p_b}")))
                .hasMessageContaining("'filterQueries' references $p_b but 'parameters' has no entry 'p_b'");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "facetQueries", "{!term f=b_s v=$p_b}"))
                .hasMessageContaining("'facetQueries' references $p_b");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "facetLimit", 5))
                .hasMessageContaining("'facetLimit' and 'facetMinCount' are only used with");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "facetFields", "kind_s", "facetLimit", 1001))
                .hasMessageContaining("'facetLimit' must be between 1 and 1000, but is 1001");
    }

    @Test
    void requestParametersSolrInterpretsAreRefused() {
        for (String name : List.of("rows", "shards", "qt", "wt", "fl", "useParams", "rollback", "NOW", "stream.body")) {
            assertThatThrownBy(() -> run(SolrOperation.QUERY, "parameters", Map.of(name, "x")))
                    .as(name)
                    .hasMessageContaining("Parameter name '" + name + "' is not allowed");
        }
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "parameters", Map.of("p_owner", Map.of("a", 1))))
                .hasMessageContaining("parameter 'p_owner' must be text, a number");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "parameters", "owner=alice"))
                .hasMessageContaining("'parameters' must be a map");
    }

    @Test
    void anInvalidQueryFailsWithTheStatusAndWithoutSolrsReason() {
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "sort", "no_such_field asc"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-query on collection 'documents' (connection 'default') failed with HTTP 400")
                .hasMessageContaining("the reason is not shown because Solr may quote a value of the request")
                .satisfies(e ->
                        assertThat(((SolrConnectorException) e).getStatus()).isEqualTo(400));
    }

    @Test
    void fieldsSortAndFacetFieldsCannotCarryFunctionsOrLocalParameters() {
        addInvoices();
        String function = "query({!lucene v='owner_s:" + p + "alice'})";
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "fields", "id," + function))
                .hasMessage("'fields' must contain only field names (function queries and local parameters are not"
                        + " allowed)");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "sort", function + " desc"))
                .hasMessageContaining("'sort' must be a comma separated list of '<field> asc|desc'");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "facetFields", "{!ex=x}kind_s"))
                .hasMessageContaining("'facetFields' must contain only field names");
        // the legal forms still work against Solr
        Map<String, Object> out = run(
                SolrOperation.QUERY,
                "query",
                "id:" + p + "*",
                "fields",
                "id,score,[child]",
                "sort",
                "amount_i desc, id asc",
                "facetFields",
                "kind_s");
        assertThat(out.get("numFound")).isEqualTo(4L);
    }

    @Test
    void aQueryFailureDoesNotQuoteTheValueOfAParameter() {
        String secret = "secret-" + p;
        Map<String, Object> parameters = Map.of("p_date", secret);

        assertThatThrownBy(() ->
                        run(SolrOperation.QUERY, "query", "{!field f=received_dt v=$p_date}", "parameters", parameters))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-query on collection 'documents' (connection 'default') failed with HTTP 400")
                .satisfies(e -> assertNoSecret(e, secret));
        assertThatThrownBy(() -> run(
                        SolrOperation.DELETE, "query", "{!field f=received_dt v=$p_date}", "parameters", parameters))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining(
                        "solr-delete on collection 'documents' (connection 'default') failed with HTTP 400")
                .satisfies(e -> assertNoSecret(e, secret));
    }

    private static void assertNoSecret(Throwable failure, String... secrets) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage()))
                    .as(t.getClass().getName())
                    .doesNotContain(secrets);
        }
    }

    @Test
    void aCommaSeparatedTextBindsAListOfValuesForTheTermsParser() {
        addInvoices();

        Map<String, Object> out = run(
                SolrOperation.QUERY,
                "query",
                "{!terms f=kind_s v=$p_kinds}",
                "filterQueries",
                "id:" + p + "*",
                "parameters",
                Map.of("p_kinds", "invoice,receipt"));

        assertThat(out.get("numFound")).isEqualTo(3L);
    }

    @Test
    void aMacroInAQueryIsNotExpandedFromAParameter() {
        add(Map.of("id", p + "1", "owner_s", p + "a"), Map.of("id", p + "2", "owner_s", p + "b"));
        Map<String, Object> parameters = Map.of("p_owner", "x OR *:*");

        // refused, or matching nothing: never both documents
        assertThat(matchedOrRefused("owner_s:${p_owner}", List.of("id:" + p + "*"), parameters))
                .isZero();
        assertThat(matchedOrRefused("id:" + p + "*", List.of("owner_s:${p_owner}"), parameters))
                .isZero();
        try {
            run(SolrOperation.DELETE, "query", "owner_s:${p_owner}", "parameters", parameters);
        } catch (SolrConnectorException refused) {
            assertThat(refused.getMessage()).isNotBlank();
        }
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "*")).isEqualTo(2);
    }

    /** How many documents a query matches; a refusal by the connector or by Solr counts as none. */
    private long matchedOrRefused(String query, List<String> filters, Map<String, Object> parameters) {
        try {
            return (Long) run(SolrOperation.QUERY, "query", query, "filterQueries", filters, "parameters", parameters)
                    .get("numFound");
        } catch (SolrConnectorException refused) {
            assertThat(refused.getMessage()).isNotBlank();
            return 0;
        }
    }

    @Test
    void aNumberThatDoesNotParseIsNotInTheMessageOfTheFailureForAnyNumericField() {
        String secret = "12abc-" + p;
        for (String field : List.of("amount_i", "size_l", "price_d", "score_f")) {
            String query = "{!field f=" + field + " v=$p_x}";
            Map<String, Object> parameters = Map.of("p_x", secret);

            assertThatThrownBy(() -> run(SolrOperation.QUERY, "query", query, "parameters", parameters))
                    .as(field)
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("failed with HTTP 400")
                    .satisfies(e -> assertNoSecret(e, secret, "12abc"));
            assertThatThrownBy(() -> run(SolrOperation.DELETE, "query", query, "parameters", parameters))
                    .as(field)
                    .isInstanceOf(SolrConnectorException.class)
                    .hasMessageContaining("failed with HTTP 400")
                    .satisfies(e -> assertNoSecret(e, secret, "12abc"));
        }
    }

    // ---- common inputs

    @Test
    void theCollectionCanBeChosenPerCall() {
        run(SolrOperation.ADD, "collection", OTHER, "document", Map.of("id", p + "1"));

        assertThat(SolrSupport.count(OTHER, "id:" + p + "1")).isEqualTo(1);
        assertThat(SolrSupport.count(COLLECTION, "id:" + p + "1")).isZero();
        assertThat(run(SolrOperation.QUERY, "connection", "noCollection", "collection", OTHER, "query", "id:" + p + "1")
                        .get("numFound"))
                .isEqualTo(1L);
    }

    @Test
    void invalidCommonInputsFail() {
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "collection", "../admin"))
                .hasMessageContaining("'collection' must be a collection name");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "connection", "noCollection"))
                .hasMessageContaining("No 'collection' given and connection 'noCollection' has no default collection");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "connection", "nope"))
                .hasMessageContaining("Unknown Solr connection 'nope'");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "collection", "missing"))
                .isInstanceOf(SolrConnectorException.class)
                .hasMessageContaining("solr-query on collection 'missing'")
                .hasMessageContaining("HTTP 404");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "document", Map.of("id", "1")))
                .hasMessageContaining("Input 'document' is not used by solr-query");
        assertThatThrownBy(() -> run(SolrOperation.QUERY, "q", "*:*"))
                .hasMessageContaining("Unknown input 'q' for solr-query");
    }

    private static <V> Map<String, V> orderedMap(Object... keysAndValues) {
        Map<String, V> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            @SuppressWarnings("unchecked")
            V value = (V) keysAndValues[i + 1];
            map.put((String) keysAndValues[i], value);
        }
        return map;
    }

    private static Map<String, Object> singletonNull(String key) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(key, null);
        return map;
    }
}
