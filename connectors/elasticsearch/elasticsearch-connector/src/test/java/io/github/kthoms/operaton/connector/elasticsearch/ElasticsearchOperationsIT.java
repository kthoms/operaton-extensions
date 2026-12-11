/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchSupport.count;
import static io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchSupport.in;
import static io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchSupport.source;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.operaton.spin.json.SpinJsonNode;

/** Every operation against a real Elasticsearch: the request that is sent and the answer that is mapped. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ElasticsearchOperationsIT {

    ElasticsearchClientRegistry registry;
    ElasticsearchOperations operations;
    String index;

    @BeforeAll
    void connect() {
        ElasticsearchConnectionProperties properties = ElasticsearchSupport.properties();
        properties.setMaxSize(50);
        ElasticsearchConnectionProperties lazy = ElasticsearchSupport.properties();
        lazy.setRefresh("false");
        registry = new ElasticsearchClientRegistry(Map.of("default", properties, "lazy", lazy));
        operations = new ElasticsearchOperations(registry);
    }

    @AfterAll
    void close() {
        registry.close();
    }

    @BeforeEach
    void freshIndex() {
        index = ElasticsearchSupport.uniqueIndex();
    }

    static com.fasterxml.jackson.databind.JsonNode json(String text) {
        try {
            return ElasticsearchSupport.JSON.readTree(text);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    Map<String, Object> run(ElasticsearchOperation operation, Object... inputs) {
        return operations.execute(operation, in(inputs));
    }

    Map<String, Object> run(ElasticsearchOperation operation, Map<String, Object> inputs) {
        return operations.execute(operation, inputs);
    }

    void seed(String... idsAndNames) {
        for (int i = 0; i < idsAndNames.length; i += 2) {
            run(
                    ElasticsearchOperation.INDEX,
                    "index",
                    index,
                    "id",
                    idsAndNames[i],
                    "document",
                    Map.of("name", idsAndNames[i + 1], "rank", i / 2, "tags", List.of("t" + (i / 2 % 2))));
        }
    }

    // ------------------------------------------------------------------ index

    @Test
    void indexWithAnIdCreatesThenReplaces() {
        Map<String, Object> first =
                run(ElasticsearchOperation.INDEX, "index", index, "id", "o-1", "document", Map.of("status", "NEW"));
        assertThat(first)
                .containsEntry("id", "o-1")
                .containsEntry("index", index)
                .containsEntry("result", "created")
                .containsEntry("version", 1L);
        assertThat(first.get("seqNo")).isInstanceOf(Long.class);
        assertThat(first.get("primaryTerm")).isInstanceOf(Long.class);

        Map<String, Object> second =
                run(ElasticsearchOperation.INDEX, "index", index, "id", "o-1", "document", "{\"status\": \"SHIPPED\"}");
        assertThat(second).containsEntry("result", "updated").containsEntry("version", 2L);
        assertThat(source(index, "o-1").path("status").asText()).isEqualTo("SHIPPED");
    }

    @Test
    void indexWithoutAnIdGeneratesOne() {
        Map<String, Object> a = run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of("n", 1));
        Map<String, Object> b = run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of("n", 1));

        assertThat(a.get("id")).isNotNull().isNotEqualTo(b.get("id"));
        assertThat(a).containsEntry("result", "created");
        assertThat(count(index)).isEqualTo(2);
    }

    @Test
    void createOnlyFailsOnAnExistingDocumentWithStatus409() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "x", "document", Map.of("v", 1));

        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.INDEX,
                        "index",
                        index,
                        "id",
                        "x",
                        "document",
                        Map.of("v", 2),
                        "createOnly",
                        true))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("version_conflict_engine_exception")
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(409));
        assertThat(source(index, "x").path("v").asInt()).isEqualTo(1);
    }

    @Test
    void idsWithSpecialCharactersAreEncoded() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "a/b c?d", "document", Map.of("v", 1));

        assertThat(run(ElasticsearchOperation.GET, "index", index, "id", "a/b c?d"))
                .containsEntry("found", true);
        assertThat(source(index, "a/b c?d").path("v").asInt()).isEqualTo(1);
    }

    @Test
    void theConnectionDefaultRefreshAppliesAndACallCanOverrideIt() {
        // 'lazy' refreshes in the background only: a search right after the write misses the document
        run(ElasticsearchOperation.INDEX, "connection", "lazy", "index", index, "id", "1", "document", Map.of("v", 1));
        Map<String, Object> early = run(ElasticsearchOperation.SEARCH, "connection", "lazy", "index", index);
        // the first refresh of an index can come at any moment within a second; count is only asserted when written
        // with refresh
        run(
                ElasticsearchOperation.INDEX,
                "connection",
                "lazy",
                "index",
                index,
                "id",
                "2",
                "document",
                Map.of("v", 2),
                "refresh",
                "wait_for");
        Map<String, Object> late = run(ElasticsearchOperation.SEARCH, "connection", "lazy", "index", index);

        assertThat((Long) early.get("total")).isLessThanOrEqualTo(1L);
        assertThat(late).containsEntry("total", 2L);
    }

    @Test
    void indexRejectsBadInputs() {
        assertThatThrownBy(() -> run(ElasticsearchOperation.INDEX, "index", index))
                .hasMessageContaining("Input 'document' is required");
        assertThatThrownBy(() -> run(ElasticsearchOperation.INDEX, "index", index, "document", "[1]"))
                .hasMessageContaining("'document' must be a JSON object");
        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of(), "createOnly", true))
                .hasMessageContaining("'createOnly' needs an 'id'");
        assertThatThrownBy(() -> run(ElasticsearchOperation.INDEX, "index", "a,b", "document", Map.of()))
                .hasMessageContaining("must name one index");
        assertThatThrownBy(() -> run(ElasticsearchOperation.INDEX, "document", Map.of()))
                .hasMessageContaining("has no default-index");
        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of(), "refresh", "later"))
                .hasMessageContaining("'refresh' must be");
        assertThatThrownBy(() -> run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of(), "query", "{}"))
                .hasMessageContaining("Input 'query' is not read by this operation");
        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.INDEX, "connection", "nope", "index", index, "document", Map.of()))
                .hasMessageContaining("Unknown Elasticsearch connection 'nope'");
    }

    @Test
    void aMappingConflictIsReportedWithElasticsearchsReason() {
        ElasticsearchSupport.createIndex(index, "{\"properties\":{\"n\":{\"type\":\"integer\"}}}");

        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of("n", "not a number")))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("elasticsearch-index:")
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("document_parsing_exception")
                .hasMessageContaining("failed to parse field [n]")
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(400));
    }

    // ------------------------------------------------------------------ get

    @Test
    void getReturnsTheSourceAndMetadata() {
        run(
                ElasticsearchOperation.INDEX,
                "index",
                index,
                "id",
                "1",
                "document",
                Map.of("name", "Ada", "address", Map.of("city", "London"), "age", 36));

        Map<String, Object> out = run(ElasticsearchOperation.GET, "index", index, "id", "1");

        assertThat(out).containsEntry("found", true).containsEntry("id", "1").containsEntry("version", 1L);
        assertThat(out.get("result")).isEqualTo(Map.of("name", "Ada", "address", Map.of("city", "London"), "age", 36));
        assertThat(out.keySet()).containsExactlyInAnyOrderElementsOf(ElasticsearchOperation.GET.outputs());
    }

    @Test
    void getFiltersTheSource() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "1", "document", Map.of("a", 1, "b", 2, "c", 3));

        assertThat(run(ElasticsearchOperation.GET, "index", index, "id", "1", "sourceIncludes", "a, b")
                        .get("result"))
                .isEqualTo(Map.of("a", 1, "b", 2));
        assertThat(run(ElasticsearchOperation.GET, "index", index, "id", "1", "sourceExcludes", List.of("a"))
                        .get("result"))
                .isEqualTo(Map.of("b", 2, "c", 3));
    }

    @Test
    void aMissingDocumentFailsUnlessAllowed() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "1", "document", Map.of());

        assertThatThrownBy(() -> run(ElasticsearchOperation.GET, "index", index, "id", "nope"))
                .hasMessageContaining("Document 'nope' not found")
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(404));

        Map<String, Object> out = run(ElasticsearchOperation.GET, "index", index, "id", "nope", "allowMissing", true);
        assertThat(out)
                .containsEntry("found", false)
                .containsEntry("result", null)
                .containsEntry("version", null);
        assertThat(out.keySet()).containsExactlyInAnyOrderElementsOf(ElasticsearchOperation.GET.outputs());
    }

    @Test
    void aMissingIndexAlwaysFailsEvenWithAllowMissing() {
        assertThatThrownBy(() -> run(ElasticsearchOperation.GET, "index", index, "id", "1", "allowMissing", true))
                .hasMessageContaining("index_not_found_exception");
    }

    @Test
    void getCanReturnSpinJson() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "1", "document", Map.of("name", "Ada"));

        Object result = run(ElasticsearchOperation.GET, "index", index, "id", "1", "resultAs", "json")
                .get("result");

        assertThat(result).isInstanceOf(SpinJsonNode.class);
        assertThat(((SpinJsonNode) result).prop("name").stringValue()).isEqualTo("Ada");
        assertThatThrownBy(() -> run(ElasticsearchOperation.GET, "index", index, "id", "1", "resultAs", "xml"))
                .hasMessageContaining("'resultAs' must be map or json");
    }

    // ------------------------------------------------------------------ update

    @Test
    void updateMergesAPartialDocument() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "1", "document", Map.of("status", "NEW", "total", 10));

        Map<String, Object> out =
                run(ElasticsearchOperation.UPDATE, "index", index, "id", "1", "document", Map.of("status", "PAID"));

        assertThat(out).containsEntry("result", "updated").containsEntry("version", 2L);
        assertThat(source(index, "1")).isEqualTo(json("{\"status\":\"PAID\",\"total\":10}"));
        assertThat(run(ElasticsearchOperation.UPDATE, "index", index, "id", "1", "document", Map.of("status", "PAID")))
                .containsEntry("result", "noop");
    }

    @Test
    void updateRunsAScriptWithParams() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "1", "document", Map.of("total", 10));

        run(
                ElasticsearchOperation.UPDATE,
                "index",
                index,
                "id",
                "1",
                "script",
                "{\"source\": \"ctx._source.total += params.delta\", \"params\": {\"delta\": {\"$param\": \"delta\"}}}",
                "delta",
                5);

        assertThat(source(index, "1").path("total").asInt()).isEqualTo(15);
    }

    @Test
    void updateOfAMissingDocumentFailsUnlessUpserted() {
        assertThatThrownBy(
                        () -> run(ElasticsearchOperation.UPDATE, "index", index, "id", "9", "document", Map.of("a", 1)))
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(404));

        run(ElasticsearchOperation.INDEX, "index", index, "id", "seed", "document", Map.of());
        assertThat(run(
                        ElasticsearchOperation.UPDATE,
                        "index",
                        index,
                        "id",
                        "9",
                        "document",
                        Map.of("a", 1),
                        "docAsUpsert",
                        true))
                .containsEntry("result", "created");
        assertThat(run(
                        ElasticsearchOperation.UPDATE,
                        "index",
                        index,
                        "id",
                        "8",
                        "document",
                        Map.of("a", 1),
                        "upsert",
                        Map.of("a", 0, "new", true)))
                .containsEntry("result", "created");
        assertThat(source(index, "8")).isEqualTo(json("{\"a\":0,\"new\":true}"));
    }

    @Test
    void updateRejectsAmbiguousInputs() {
        assertThatThrownBy(() -> run(ElasticsearchOperation.UPDATE, "index", index, "id", "1"))
                .hasMessageContaining("exactly one of 'document'");
        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.UPDATE,
                        "index",
                        index,
                        "id",
                        "1",
                        "document",
                        Map.of(),
                        "script",
                        Map.of("source", "x")))
                .hasMessageContaining("exactly one of 'document'");
        assertThatThrownBy(() -> run(ElasticsearchOperation.UPDATE, "index", index, "document", Map.of()))
                .hasMessageContaining("Input 'id' is required");
        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.UPDATE,
                        "index",
                        index,
                        "id",
                        "1",
                        "document",
                        Map.of(),
                        "docAsUpsert",
                        true,
                        "upsert",
                        Map.of()))
                .hasMessageContaining("'docAsUpsert'");
    }

    // ------------------------------------------------------------------ delete

    @Test
    void deleteByIdIsIdempotent() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "1", "document", Map.of());

        assertThat(run(ElasticsearchOperation.DELETE, "index", index, "id", "1"))
                .containsEntry("result", "deleted")
                .containsEntry("deleted", 1L);
        assertThat(run(ElasticsearchOperation.DELETE, "index", index, "id", "1"))
                .containsEntry("result", "not_found")
                .containsEntry("deleted", 0L);
        assertThat(count(index)).isZero();
    }

    @Test
    void deleteByQueryRemovesEveryMatchAndOnlyThose() {
        seed("1", "ada", "2", "bob", "3", "ada");

        Map<String, Object> out = run(
                ElasticsearchOperation.DELETE,
                "index",
                index,
                "query",
                "{\"term\": {\"name.keyword\": {\"value\": {\"$param\": \"name\"}}}}",
                "name",
                "ada");

        assertThat(out)
                .containsEntry("result", "deleted")
                .containsEntry("deleted", 2L)
                .containsEntry("total", 2L)
                .containsEntry("versionConflicts", 0L);
        assertThat(count(index)).isEqualTo(1);
        assertThat(run(
                        ElasticsearchOperation.DELETE,
                        "index",
                        index,
                        "query",
                        Map.of("term", Map.of("name.keyword", "zed"))))
                .containsEntry("result", "not_found")
                .containsEntry("deleted", 0L);
    }

    @Test
    void deleteByQueryNeedsMatchAllWrittenOut() {
        seed("1", "ada", "2", "bob");

        assertThatThrownBy(() -> run(ElasticsearchOperation.DELETE, "index", index))
                .hasMessageContaining("exactly one of 'id'");
        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.DELETE,
                        "index",
                        index,
                        "id",
                        "1",
                        "query",
                        Map.of("match_all", Map.of())))
                .hasMessageContaining("exactly one of 'id'");
        assertThat(count(index)).isEqualTo(2);

        assertThat(run(
                        ElasticsearchOperation.DELETE,
                        "index",
                        index,
                        "query",
                        Map.of("match_all", Map.of()),
                        "refresh",
                        "wait_for"))
                .containsEntry("deleted", 2L);
        assertThat(count(index)).isZero();
        assertThatThrownBy(
                        () -> run(ElasticsearchOperation.DELETE, "index", index, "id", "1", "proceedOnConflicts", true))
                .hasMessageContaining("only apply to delete by 'query'");
    }

    // ------------------------------------------------------------------ search

    @Test
    void searchWithoutAQueryMatchesAll() {
        seed("1", "ada", "2", "bob", "3", "cy");

        Map<String, Object> out = run(ElasticsearchOperation.SEARCH, "index", index);

        assertThat(out)
                .containsEntry("total", 3L)
                .containsEntry("totalRelation", "eq")
                .containsEntry("count", 3)
                .containsEntry("aggregations", null);
        assertThat(out.get("took")).isInstanceOf(Long.class);
        assertThat((List<?>) out.get("result")).hasSize(3);
        assertThat(out.keySet()).containsExactlyInAnyOrderElementsOf(ElasticsearchOperation.SEARCH.outputs());
    }

    @Test
    void searchFiltersSortsAndPages() {
        seed("1", "ada", "2", "bob", "3", "cy", "4", "dee", "5", "eve");

        Map<String, Object> page = run(
                ElasticsearchOperation.SEARCH,
                "index",
                index,
                "query",
                "{\"range\": {\"rank\": {\"gte\": {\"$param\": \"min\"}}}}",
                "min",
                1,
                "sort",
                "[{\"rank\": \"desc\"}]",
                "from",
                1,
                "size",
                2,
                "sourceIncludes",
                "name");

        assertThat(page).containsEntry("total", 4L).containsEntry("count", 2);
        assertThat(page.get("result")).isEqualTo(List.of(Map.of("name", "dee"), Map.of("name", "cy")));
    }

    @Test
    void searchAcceptsASortFieldNameOrObject() {
        seed("1", "bob", "2", "ada");
        assertThat(names(run(ElasticsearchOperation.SEARCH, "index", index, "sort", "name.keyword:desc")))
                .containsExactly("bob", "ada");

        assertThat(names(run(ElasticsearchOperation.SEARCH, "index", index, "sort", "name.keyword")))
                .containsExactly("ada", "bob");
        assertThat(names(run(ElasticsearchOperation.SEARCH, "index", index, "sort", Map.of("name.keyword", "desc"))))
                .containsExactly("bob", "ada");
    }

    @SuppressWarnings("unchecked")
    private static List<String> names(Map<String, Object> out) {
        return ((List<Map<String, Object>>) out.get("result"))
                .stream().map(d -> (String) d.get("name")).toList();
    }

    @Test
    void aPlaceholderValueCannotInjectQueryStructure() {
        seed("1", "ada", "2", "bob");
        String hostile = "ada\"}}}, \"query2\": {\"match_all\": {}}, {\"term\": {\"x\": {\"y\": \"";

        Map<String, Object> out = run(
                ElasticsearchOperation.SEARCH,
                "index",
                index,
                "query",
                "{\"term\": {\"name.keyword\": {\"value\": {\"$param\": \"name\"}}}}",
                "name",
                hostile);

        assertThat(out).containsEntry("total", 0L);
    }

    @Test
    void searchReportsTheTotalBeyondThePageAndALowerBound() {
        for (int i = 0; i < 12; i++) {
            run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of("n", i));
        }

        Map<String, Object> out = run(ElasticsearchOperation.SEARCH, "index", index);

        assertThat(out).containsEntry("total", 12L).containsEntry("count", 10);
    }

    @Test
    void hitsFormatCarriesIdIndexScoreAndSource() {
        seed("7", "ada");

        List<?> hits = (List<?>) run(
                        ElasticsearchOperation.SEARCH,
                        "index",
                        index,
                        "resultFormat",
                        "HITS",
                        "query",
                        Map.of("match", Map.of("name", "ada")))
                .get("result");

        assertThat(hits).hasSize(1);
        Map<?, ?> hit = (Map<?, ?>) hits.get(0);
        assertThat(hit.get("id")).isEqualTo("7");
        assertThat(hit.get("index")).isEqualTo(index);
        assertThat(hit.get("score")).isInstanceOf(Number.class);
        assertThat(((Map<?, ?>) hit.get("source")).get("name")).isEqualTo("ada");
    }

    @Test
    void includeIdAddsTheDocumentId() {
        seed("7", "ada");

        List<?> docs = (List<?>) run(ElasticsearchOperation.SEARCH, "index", index, "includeId", true)
                .get("result");

        assertThat(((Map<?, ?>) docs.get(0)).get("_id")).isEqualTo("7");
    }

    @Test
    void singleDocumentFailsOnZeroUnlessAllowedAndAlwaysOnSeveral() {
        seed("1", "ada", "2", "bob", "3", "bob");
        Map<String, Object> ada = run(
                ElasticsearchOperation.SEARCH,
                "index",
                index,
                "resultFormat",
                "SINGLE_DOCUMENT",
                "query",
                Map.of("term", Map.of("name.keyword", "ada")));
        assertThat(((Map<?, ?>) ada.get("result")).get("name")).isEqualTo("ada");

        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.SEARCH,
                        "index",
                        index,
                        "resultFormat",
                        "SINGLE_DOCUMENT",
                        "query",
                        Map.of("term", Map.of("name.keyword", "zed"))))
                .hasMessageContaining("matches no document");
        Map<String, Object> none = run(
                ElasticsearchOperation.SEARCH,
                "index",
                index,
                "resultFormat",
                "SINGLE_DOCUMENT",
                "allowEmpty",
                true,
                "query",
                Map.of("term", Map.of("name.keyword", "zed")));
        assertThat(none).containsEntry("result", null).containsEntry("total", 0L);

        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.SEARCH,
                        "index",
                        index,
                        "resultFormat",
                        "SINGLE_DOCUMENT",
                        "query",
                        Map.of("term", Map.of("name.keyword", "bob"))))
                .hasMessageContaining("matches 2 documents");
        assertThatThrownBy(() -> run(ElasticsearchOperation.SEARCH, "index", index, "allowEmpty", true))
                .hasMessageContaining("'allowEmpty' only applies");
    }

    @Test
    void aggregationsAreReturnedAsOutput() {
        seed("1", "ada", "2", "bob", "3", "bob");

        Map<String, Object> out = run(
                ElasticsearchOperation.SEARCH,
                "index",
                index,
                "size",
                0,
                "aggregations",
                "{\"by_name\": {\"terms\": {\"field\": \"name.keyword\"}}, \"avg_rank\": {\"avg\": {\"field\": \"rank\"}}}");

        assertThat(out).containsEntry("count", 0).containsEntry("total", 3L);
        Map<?, ?> aggs = (Map<?, ?>) out.get("aggregations");
        assertThat(((Map<?, ?>) aggs.get("avg_rank")).get("value")).isEqualTo(1.0);
        List<?> buckets = (List<?>) ((Map<?, ?>) aggs.get("by_name")).get("buckets");
        assertThat(buckets).hasSize(2);
        assertThat(((Map<?, ?>) buckets.get(0)).get("key")).isEqualTo("bob");
        assertThat(((Map<?, ?>) buckets.get(0)).get("doc_count")).isEqualTo(2);
    }

    @Test
    void searchCanReturnSpinJson() {
        seed("1", "ada");

        Object result = run(ElasticsearchOperation.SEARCH, "index", index, "resultAs", "json")
                .get("result");

        assertThat(result).isInstanceOf(SpinJsonNode.class);
        assertThat(((SpinJsonNode) result).elements()).hasSize(1);
    }

    @Test
    void searchMoreThanMaxSizeFailsBeforeAnythingIsLoaded() {
        assertThatThrownBy(() -> run(ElasticsearchOperation.SEARCH, "index", index, "size", 51))
                .hasMessageContaining("exceeds the maximum of 50")
                .hasMessageContaining("connection 'default'");
    }

    @Test
    void searchCanSpanIndicesByPatternOrList() {
        String other = ElasticsearchSupport.uniqueIndex();
        run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of("a", 1));
        run(ElasticsearchOperation.INDEX, "index", other, "document", Map.of("a", 1));

        assertThat(run(ElasticsearchOperation.SEARCH, "index", index + "," + other))
                .containsEntry("total", 2L);
        assertThat(run(ElasticsearchOperation.SEARCH, "index", other + "*")).containsEntry("total", 1L);
    }

    @Test
    void aMissingIndexFailsUnlessIgnoreUnavailableTurnsItIntoAnEmptyResult() {
        assertThatThrownBy(() -> run(ElasticsearchOperation.SEARCH, "index", index))
                .hasMessageContaining("index_not_found_exception");

        Map<String, Object> out = run(ElasticsearchOperation.SEARCH, "index", index, "ignoreUnavailable", true);
        assertThat(out).containsEntry("total", 0L).containsEntry("count", 0);
        assertThat((List<?>) out.get("result")).isEmpty();
        assertThat(run(
                        ElasticsearchOperation.DELETE,
                        "index",
                        index,
                        "query",
                        Map.of("match_all", Map.of()),
                        "ignoreUnavailable",
                        true))
                .containsEntry("deleted", 0L)
                .containsEntry("result", "not_found");
        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.DELETE, "index", index, "query", Map.of("match_all", Map.of())))
                .hasMessageContaining("index_not_found_exception");
        assertThatThrownBy(
                        () -> run(ElasticsearchOperation.DELETE, "index", index, "id", "1", "ignoreUnavailable", true))
                .hasMessageContaining("only apply to delete by 'query'");
    }

    @Test
    void anInvalidQueryFailsWithElasticsearchsReason() {
        run(ElasticsearchOperation.INDEX, "index", index, "document", Map.of("a", 1));

        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.SEARCH, "index", index, "query", Map.of("no_such_query", Map.of())))
                .hasMessageContaining("elasticsearch-search:")
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("no_such_query");
        assertThatThrownBy(() -> run(ElasticsearchOperation.SEARCH, "index", index, "query", "{broken"))
                .hasMessageContaining("'query' is not valid JSON");
        assertThatThrownBy(() -> run(ElasticsearchOperation.SEARCH, "index", index, "size", -1))
                .hasMessageContaining("'size'");
        assertThatThrownBy(() -> run(ElasticsearchOperation.SEARCH, "index", index, "resultFormat", "TABLE"))
                .hasMessageContaining("Unknown resultFormat");
    }

    // ------------------------------------------------------------------ bulk

    @Test
    void bulkIndexesEveryDocumentInBatches() {
        List<Map<String, Object>> docs = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            docs.add(Map.of("sku", "S-" + i, "qty", i));
        }

        Map<String, Object> out =
                run(ElasticsearchOperation.BULK, "index", index, "documents", docs, "idField", "sku", "batchSize", 2);

        assertThat(out).containsEntry("indexed", 5L).containsEntry("failed", 0L);
        assertThat(out.get("ids")).isEqualTo(List.of("S-0", "S-1", "S-2", "S-3", "S-4"));
        assertThat((List<?>) out.get("failures")).isEmpty();
        assertThat(count(index)).isEqualTo(5);
        assertThat(source(index, "S-3").path("qty").asInt()).isEqualTo(3);
    }

    @Test
    void bulkWithoutAnIdFieldGeneratesIdsAndTheIndexActionReplaces() {
        Map<String, Object> out =
                run(ElasticsearchOperation.BULK, "index", index, "documents", "[{\"a\": 1}, {\"a\": 2}]");
        assertThat((List<?>) out.get("ids")).hasSize(2).doesNotContainNull();
        assertThat(count(index)).isEqualTo(2);

        run(
                ElasticsearchOperation.BULK,
                "index",
                index,
                "idField",
                "k",
                "documents",
                List.of(Map.of("k", "x", "v", 1)));
        run(
                ElasticsearchOperation.BULK,
                "index",
                index,
                "idField",
                "k",
                "documents",
                List.of(Map.of("k", "x", "v", 2)));
        assertThat(count(index)).isEqualTo(3);
        assertThat(source(index, "x").path("v").asInt()).isEqualTo(2);
    }

    @Test
    void bulkStopsAfterTheFirstBatchWithARejectionAndSaysWhatWasWrittenAndWhatWasNotSent() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "b", "document", Map.of("v", "old"));
        List<Map<String, Object>> docs = List.of(Map.of("k", "a"), Map.of("k", "b"), Map.of("k", "c"));

        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.BULK,
                        "index",
                        index,
                        "documents",
                        docs,
                        "idField",
                        "k",
                        "action",
                        "create",
                        "batchSize",
                        2))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("1 document(s) were rejected")
                .hasMessageContaining("(1 written, 1 not sent")
                .hasMessageContaining("version_conflict_engine_exception");
        // "a" of the first batch was written, "c" of the second was never sent
        assertThat(count(index)).isEqualTo(2);
        assertThat(source(index, "c")).isNull();
        assertThat(source(index, "b").path("v").asText()).isEqualTo("old");
    }

    @Test
    @SuppressWarnings("unchecked")
    void bulkCanReportFailuresAsOutputInstead() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "b", "document", Map.of());
        List<Map<String, Object>> docs = List.of(Map.of("k", "a"), Map.of("k", "b"));

        Map<String, Object> out = run(
                ElasticsearchOperation.BULK,
                "index",
                index,
                "documents",
                docs,
                "idField",
                "k",
                "action",
                "create",
                "failOnError",
                false);

        assertThat(out).containsEntry("indexed", 1L).containsEntry("failed", 1L);
        Map<String, Object> failure = ((List<Map<String, Object>>) out.get("failures")).get(0);
        assertThat(failure)
                .containsEntry("position", 1)
                .containsEntry("id", "b")
                .containsEntry("status", 409);
        assertThat((String) failure.get("error")).startsWith("version_conflict_engine_exception");
    }

    @Test
    void bulkValidatesEverythingBeforeSendingAnything() {
        List<Map<String, Object>> docs = List.of(Map.of("k", "a"), Map.of("other", "no key"));

        assertThatThrownBy(() -> run(ElasticsearchOperation.BULK, "index", index, "documents", docs, "idField", "k"))
                .hasMessageContaining("'documents'[1] has no scalar field 'k'");
        assertThatThrownBy(() -> run(ElasticsearchOperation.BULK, "index", index, "documents", List.of(Map.of(), 5)))
                .hasMessageContaining("'documents'[1] must be a JSON object");
        assertThatThrownBy(() -> run(ElasticsearchOperation.BULK, "index", index, "documents", List.of()))
                .hasMessageContaining("must not be empty");
        assertThatThrownBy(
                        () -> run(ElasticsearchOperation.BULK, "index", index, "documents", docs, "action", "delete"))
                .hasMessageContaining("Unknown action");
        assertThatThrownBy(() -> run(ElasticsearchOperation.BULK, "index", index, "documents", docs, "batchSize", 0))
                .hasMessageContaining("'batchSize' must be between");
        assertThatThrownBy(() ->
                        run(ElasticsearchOperation.BULK, "index", index, "documents", docs, "failOnError", "maybe"))
                .hasMessageContaining("'failOnError' must be true or false");
        // nothing was written, not even document "a"
        assertThatThrownBy(() -> count(index)).hasMessageContaining("index_not_found_exception");
    }

    @Test
    void theDefaultIndexOfTheConnectionIsUsed() {
        ElasticsearchConnectionProperties p = ElasticsearchSupport.properties();
        p.setDefaultIndex(index);
        ElasticsearchOperations withDefault =
                new ElasticsearchOperations(new ElasticsearchClientRegistry(Map.of("x", p)));

        withDefault.execute(ElasticsearchOperation.INDEX, in("id", "1", "document", Map.of("a", 1)));

        assertThat(withDefault.execute(ElasticsearchOperation.SEARCH, in())).containsEntry("total", 1L);
        assertThat(count(index)).isEqualTo(1);
    }

    @Test
    void anIdMayContainCommasAndRoundTrips() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "a,b", "document", Map.of("v", 1));

        assertThat(run(ElasticsearchOperation.GET, "index", index, "id", "a,b"))
                .containsEntry("found", true)
                .containsEntry("id", "a,b");
        assertThat(source(index, "a,b").path("v").asInt()).isEqualTo(1);
        run(ElasticsearchOperation.UPDATE, "index", index, "id", "a,b", "document", Map.of("v", 2));
        assertThat(source(index, "a,b").path("v").asInt()).isEqualTo(2);
        assertThat(run(ElasticsearchOperation.DELETE, "index", index, "id", "a,b"))
                .containsEntry("result", "deleted");
        assertThat(count(index)).isZero();
        for (String dot : List.of(".", "..")) {
            assertThatThrownBy(() -> run(ElasticsearchOperation.GET, "index", index, "id", dot))
                    .hasMessageContaining("'.' or '..'");
        }
    }

    @Test
    void anAbortedBulkStillHonoursTheRequestedRefresh() {
        run(ElasticsearchOperation.INDEX, "index", index, "id", "b", "document", Map.of());
        List<Map<String, Object>> docs = List.of(Map.of("k", "a"), Map.of("k", "b"), Map.of("k", "c"));

        // 'lazy' refreshes in the background only; the call asks for wait_for, so "a" must be searchable at once
        assertThatThrownBy(() -> run(
                        ElasticsearchOperation.BULK,
                        "connection",
                        "lazy",
                        "index",
                        index,
                        "documents",
                        docs,
                        "idField",
                        "k",
                        "action",
                        "create",
                        "batchSize",
                        2,
                        "refresh",
                        "wait_for"))
                .hasMessageContaining("1 written, 1 not sent");

        assertThat(run(ElasticsearchOperation.SEARCH, "connection", "lazy", "index", index))
                .containsEntry("total", 2L);
    }

    @Test
    void anIdOfExactly512BytesRoundTripsAndALongerOneIsRefusedBeforeAnyRequest() {
        String longest = "x".repeat(512);
        Map<String, Object> written =
                run(ElasticsearchOperation.INDEX, "index", index, "id", longest, "document", Map.of("v", 1));
        assertThat(written).containsEntry("id", longest);
        assertThat(source(index, longest).path("v").asInt()).isEqualTo(1);
        // 170 euro signs are 510 bytes: accepted, and the percent-encoded path (1530 characters) still round-trips
        String multiByte = "\u20ac".repeat(170);
        assertThat(run(ElasticsearchOperation.INDEX, "index", index, "id", multiByte, "document", Map.of("v", 1)))
                .containsEntry("id", multiByte);
        assertThat(run(ElasticsearchOperation.GET, "index", index, "id", multiByte))
                .containsEntry("found", true)
                .containsEntry("id", multiByte);

        // 171 euro signs are 513 bytes in UTF-8 although only 171 characters
        for (String tooLong : List.of("x".repeat(513), "\u20ac".repeat(171))) {
            assertThatThrownBy(() -> run(
                            ElasticsearchOperation.INDEX, "index", index, "id", tooLong, "document", Map.of("v", 2)))
                    .hasMessageContaining("An id must not be longer than 512 bytes (UTF-8), but has 513 bytes");
            // a get that would echo the id as its output 'id' is refused as well, also with allowMissing
            assertThatThrownBy(
                            () -> run(ElasticsearchOperation.GET, "index", index, "id", tooLong, "allowMissing", true))
                    .hasMessageContaining("longer than 512 bytes");
            assertThatThrownBy(() -> run(ElasticsearchOperation.DELETE, "index", index, "id", tooLong))
                    .hasMessageContaining("longer than 512 bytes");
            assertThatThrownBy(() -> run(
                            ElasticsearchOperation.UPDATE, "index", index, "id", tooLong, "document", Map.of("v", 3)))
                    .hasMessageContaining("longer than 512 bytes");
            assertThatThrownBy(() -> run(
                            ElasticsearchOperation.BULK,
                            "index",
                            index,
                            "idField",
                            "k",
                            "documents",
                            List.of(Map.of("k", "fine"), Map.of("k", tooLong))))
                    .hasMessageContaining("'documents'[1]: An id must not be longer than 512 bytes");
        }
        // nothing of the refused calls was written: the bulk was validated before its first batch
        assertThat(count(index)).isEqualTo(2);
    }

    @Test
    void aDeleteByIdOnAMissingIndexFails() {
        String missing = ElasticsearchSupport.uniqueIndex();

        assertThatThrownBy(() -> run(ElasticsearchOperation.DELETE, "index", missing, "id", "1"))
                .hasMessageContaining("index_not_found_exception")
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(404));
    }
}
