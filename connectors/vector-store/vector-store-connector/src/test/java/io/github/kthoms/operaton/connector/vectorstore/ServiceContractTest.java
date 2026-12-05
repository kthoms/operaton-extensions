/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static io.github.kthoms.operaton.connector.vectorstore.Support.ingest;
import static io.github.kthoms.operaton.connector.vectorstore.Support.map;
import static io.github.kthoms.operaton.connector.vectorstore.Support.search;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.vectorstore.internal.Meta;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The behaviour every store type must show, against a real embeddings endpoint (a local server with a
 * deterministic model) and a real store; one subclass per store type.
 */
abstract class ServiceContractTest {

    static final String REFUND =
            "Refunds: if goods arrive damaged you receive a full refund within 14 days. Send photos of the damaged goods to support.";
    static final String SHIPPING =
            "Shipping: parcels leave our warehouse within two working days and arrive by courier within five days.";
    static final String PASSWORD =
            "Password reset: open the login page, choose forgot password and follow the link sent by email.";

    static FakeEmbeddingsServer fake;

    VectorStoreService service;

    /** A configuration of the store under test that no other test shares. */
    abstract StoreConfig storeConfig();

    /** Whether the store checks the size of the vectors. */
    abstract boolean checksDimension();

    @BeforeAll
    static void startServer() {
        fake = new FakeEmbeddingsServer();
    }

    @AfterAll
    static void stopServer() {
        fake.close();
    }

    @BeforeEach
    void setUp() {
        fake.reset();
        service = Support.service(fake, storeConfig(), Support.limits());
    }

    private void seed() {
        service.ingest(ingest("refund", REFUND, map("category", "billing", "priority", 2, "weight", 1.5)));
        service.ingest(ingest("shipping", SHIPPING, map("category", "logistics", "priority", 1L)));
        service.ingest(ingest("password", PASSWORD, map("category", "account", "priority", 3)));
    }

    private static List<String> documentIds(SearchResult result) {
        return result.matches().stream().map(SearchMatch::documentId).collect(Collectors.toList());
    }

    @Test
    void searchFindsTheMostRelevantChunkWithItsMetadata() {
        seed();

        SearchResult result = service.search(search("my goods arrived damaged, can I get a refund?"));

        assertThat(result.embeddingModel()).isEqualTo("fake");
        assertThat(documentIds(result)).first().isEqualTo("refund");
        SearchMatch best = result.matches().get(0);
        assertThat(best.text()).isEqualTo(REFUND);
        assertThat(best.chunkIndex()).isZero();
        assertThat(best.score()).isBetween(0.0, 1.0);
        assertThat(best.id()).isNotBlank();
        assertThat(best.metadata()).containsEntry("category", "billing").containsEntry("priority", "2");
        assertThat(best.metadata()).containsEntry("weight", "1.5");
        assertThat(best.metadata()).doesNotContainKeys("documentId", "chunkIndex", "chunkCount");
        List<Double> scores = result.matches().stream().map(SearchMatch::score).toList();
        assertThat(scores).isSortedAccordingTo(java.util.Comparator.reverseOrder());
    }

    @Test
    void anIdenticalTextScoresOne() {
        service.ingest(ingest("refund", REFUND));

        SearchResult result = service.search(search(REFUND));

        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).score()).isGreaterThan(0.999);
    }

    @Test
    void minScoreKeepsOnlyCloseChunksAndAnEmptyResultIsNotAnError() {
        seed();
        String query = "damaged goods refund";

        SearchResult all = service.search(search(query));
        double threshold = (all.matches().get(0).score() + all.matches().get(1).score()) / 2;
        SearchResult close = service.search(new VectorStoreService.SearchRequest(null, query, null, threshold, null));
        SearchResult none = service.search(new VectorStoreService.SearchRequest(null, query, null, 1.0, null));

        assertThat(all.matches()).hasSize(3);
        assertThat(all.matches().get(0).score())
                .isGreaterThan(all.matches().get(1).score());
        assertThat(close.matches()).extracting(SearchMatch::documentId).containsExactly("refund");
        assertThat(none.matches()).isEmpty();
    }

    @Test
    void maxResultsLimitsTheMatchesAndIsBounded() {
        seed();

        assertThat(service.search(search("shipping courier", 1)).matches()).hasSize(1);
        assertThat(service.search(search("shipping courier", 2)).matches()).hasSize(2);
        assertThat(service.search(search("shipping courier", 100)).matches()).hasSize(3);
        assertThatThrownBy(() -> service.search(search("x", 0)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("maxResults");
        assertThatThrownBy(() -> service.search(search("x", 101)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("maxResults");
    }

    @Test
    void minScoreMustBeAFiniteNumberBetweenZeroAndOne() {
        for (double bad : new double[] {-0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThatThrownBy(() -> service.search(new VectorStoreService.SearchRequest(null, "x", null, bad, null)))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("minScore");
        }
    }

    @Test
    void filtersMatchEqualityListsAndCombinations() {
        seed();
        String query = "refund shipping password";

        assertThat(documentIds(service.search(search(query, map("category", "logistics")))))
                .containsExactly("shipping");
        assertThat(documentIds(service.search(search(query, map("category", List.of("billing", "account"))))))
                .containsExactlyInAnyOrder("refund", "password");
        assertThat(documentIds(service.search(search(query, map("priority", 2)))))
                .containsExactly("refund");
        assertThat(documentIds(service.search(search(query, map("priority", 1)))))
                .containsExactly("shipping");
        assertThat(documentIds(service.search(search(query, map("priority", 3L)))))
                .containsExactly("password");
        assertThat(documentIds(service.search(search(query, map("priority", List.of(1, 3))))))
                .containsExactlyInAnyOrder("shipping", "password");
        assertThat(documentIds(service.search(search(query, map("weight", 1.5)))))
                .containsExactly("refund");
        assertThat(documentIds(service.search(search(query, map("category", "billing", "priority", 2)))))
                .containsExactly("refund");
        assertThat(service.search(search(query, map("category", "billing", "priority", 1)))
                        .matches())
                .isEmpty();
        assertThat(documentIds(service.search(search(query, map("documentId", "password")))))
                .containsExactly("password");
        assertThat(service.search(search(query, map("category", "unknown"))).matches())
                .isEmpty();
        assertThat(service.search(search(query, Map.of())).matches()).hasSize(3);
    }

    @Test
    void filtersAndIdsWithQuotesAndSqlAreValuesNotCode() {
        String sql = "x' OR '1'='1";
        String drop = "'; DROP TABLE x; --";
        service.ingest(ingest(sql, REFUND, map("note", drop)));
        service.ingest(ingest("other", SHIPPING, map("note", "plain")));

        assertThat(documentIds(service.search(search("refund shipping", map("documentId", sql)))))
                .containsExactly(sql);
        assertThat(documentIds(service.search(search("refund shipping", map("note", drop)))))
                .containsExactly(sql);
        assertThat(service.search(search("refund shipping", map("note", "x' OR '1'='1")))
                        .matches())
                .isEmpty();
        assertThat(service.search(search("refund shipping")).matches()).hasSize(2);
        service.delete(null, "x' OR '1'='1");
        assertThat(documentIds(service.search(search("refund shipping")))).containsExactly("other");
    }

    @Test
    void filterAndMetadataKeysAreRestrictedToASafeAlphabet() {
        for (String key : new String[] {"a'b", "a b", "", "1abc", "a;b", "a\"b", "x".repeat(65)}) {
            assertThatThrownBy(() -> service.search(search("x", map(key, "v"))))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("filter");
            assertThatThrownBy(() -> service.ingest(ingest("d", "some text", map(key, "v"))))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("metadata");
        }
    }

    @Test
    void reservedMetadataKeysAreRefused() {
        for (String key : List.of("documentId", "chunkIndex", "chunkCount")) {
            assertThatThrownBy(() -> service.ingest(ingest("d", "some text", map(key, "v"))))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("reserved");
        }
    }

    @Test
    void unsupportedMetadataValuesAreRefused() {
        for (Object value : new Object[] {true, List.of("a"), Map.of("a", "b"), Double.NaN, Float.POSITIVE_INFINITY}) {
            assertThatThrownBy(() -> service.ingest(ingest("d", "some text", map("k", value))))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("metadata");
        }
        assertThatThrownBy(() -> service.search(search("x", map("k", true))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("filter");
        assertThatThrownBy(() -> service.search(search("x", map("k", List.of()))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("filter");
        assertThatThrownBy(() -> service.search(search("x", map("k", List.of("a", 1)))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("same type");
    }

    @Test
    void metadataAndFilterEntryCountsAreBounded() {
        Map<String, Object> many = new java.util.LinkedHashMap<>();
        for (int i = 0; i <= Meta.MAX_ENTRIES; i++) {
            many.put("k" + i, "v");
        }
        assertThatThrownBy(() -> service.ingest(ingest("d", "some text", many)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("entries");
        assertThatThrownBy(() -> service.search(search("x", many)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("entries");
        assertThatThrownBy(() -> service.ingest(ingest("d", "some text", map("k", "v".repeat(2001)))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("characters");
    }

    @Test
    void chunkingHonoursSizeAndOverlapAndNumbersTheChunks() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            text.append("Sentence number ")
                    .append(i)
                    .append(" talks about topic")
                    .append(i)
                    .append(". ");
        }

        IngestResult result = service.ingest(ingest("long", text.toString(), 120, 30));

        assertThat(result.chunkCount()).isGreaterThan(5);
        SearchResult all = service.search(search("sentence topic", 100));
        assertThat(all.matches()).hasSize(result.chunkCount());
        assertThat(all.matches())
                .allSatisfy(match -> assertThat(match.text().length()).isLessThanOrEqualTo(120));
        assertThat(all.matches().stream().map(SearchMatch::chunkIndex).sorted().toList())
                .isEqualTo(java.util.stream.IntStream.range(0, result.chunkCount())
                        .boxed()
                        .toList());
        String joined = all.matches().stream().map(SearchMatch::text).collect(Collectors.joining(" "));
        for (int i = 0; i < 40; i++) {
            assertThat(joined).contains("topic" + i + ".");
        }
        SearchResult withCount = service.search(search("sentence", map("chunkIndex", 0)));
        assertThat(withCount.matches()).hasSize(1);
    }

    @Test
    void aTextThatFitsOneChunkIsOneChunkAndOneCharacterMoreIsTwo() {
        String word = "abcdefghi ";
        String fits = word.repeat(10).trim();

        assertThat(service.ingest(ingest("fits", fits, fits.length(), 0)).chunkCount())
                .isEqualTo(1);
        assertThat(service.ingest(ingest("over", fits + " z", fits.length(), 0)).chunkCount())
                .isEqualTo(2);
    }

    @Test
    void chunkSizeAndOverlapAreValidated() {
        for (int[] bad : new int[][] {{0, 0}, {-5, 0}, {100, -1}, {100, 100}, {100, 150}, {20_001, 0}, {49, 0}}) {
            assertThatThrownBy(() -> service.ingest(ingest("d", "some text", bad[0], bad[1])))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("chunk");
        }
    }

    @Test
    void ingestingAgainReplacesTheDocumentAndRepeatingIsIdempotent() {
        IngestResult first = service.ingest(ingest("kb", "Alpha beta gamma delta."));
        service.ingest(ingest("kb", "Alpha beta gamma delta."));
        assertThat(service.search(search("alpha beta", 10)).matches()).hasSize(first.chunkCount());

        service.ingest(ingest("kb", "Completely different zebra content."));

        SearchResult result = service.search(search("alpha beta zebra", 10));
        assertThat(result.matches())
                .extracting(SearchMatch::text)
                .containsExactly("Completely different zebra content.");
    }

    private static final String LONG_TEXT = "Sentence number %d talks about topic%d. ";

    private static String longText(int sentences) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < sentences; i++) {
            text.append(LONG_TEXT.formatted(i, i));
        }
        return text.toString();
    }

    private int chunksOf(String documentId) {
        return service.search(new VectorStoreService.SearchRequest(
                        null, "sentence topic", 100, null, map("documentId", documentId)))
                .matches()
                .size();
    }

    @Test
    void replaceFalseRetryDoesNotAddCopiesAndKeepsChunksBeyondTheNewText() {
        String longer = longText(40);
        int many = service.ingest(ingest("kb", longer, 120, 30)).chunkCount();
        VectorStoreService.IngestRequest again =
                new VectorStoreService.IngestRequest(null, "kb", longer, null, null, 120, 30, null, false);

        service.ingest(again);
        service.ingest(again);

        assertThat(chunksOf("kb")).isEqualTo(many);
        service.ingest(new VectorStoreService.IngestRequest(
                null, "kb", "Sentence number 0 talks about topic0.", null, null, 120, 30, null, false));
        assertThat(chunksOf("kb")).isEqualTo(many);
    }

    @Test
    void replaceTrueRemovesOnlyTheChunksBeyondTheNewCountAndOverwritesTheRest() {
        int many = service.ingest(ingest("kb", longText(40), 120, 30)).chunkCount();
        service.ingest(ingest("other", longText(40), 120, 30));
        assertThat(many).isGreaterThan(3);

        int few = service.ingest(ingest("kb", "Entirely new zebra words.")).chunkCount();

        assertThat(few).isEqualTo(1);
        SearchResult kb = service.search(
                new VectorStoreService.SearchRequest(null, "zebra sentence topic", 100, null, map("documentId", "kb")));
        assertThat(kb.matches()).extracting(SearchMatch::text).containsExactly("Entirely new zebra words.");
        assertThat(chunksOf("other")).isEqualTo(many);
    }

    @Test
    void shrinkingFromTenOrMoreChunksToFewKeepsExactlyTheNewChunks() {
        int many = service.ingest(ingest("kb", longText(40), 120, 30)).chunkCount();
        assertThat(many).isGreaterThanOrEqualTo(10);

        // 2..9 chunks: a text comparison of chunkIndex ('10' >= '2' is false) would leave stale chunks
        int few = service.ingest(ingest("kb", longText(8), 120, 30)).chunkCount();

        assertThat(few).isBetween(2, 9);
        assertThat(chunksOf("kb")).isEqualTo(few);
        assertThat(service.search(new VectorStoreService.SearchRequest(
                                null, "sentence topic", 100, null, map("documentId", "kb")))
                        .matches())
                .extracting(SearchMatch::chunkIndex)
                .containsExactlyInAnyOrderElementsOf(
                        java.util.stream.IntStream.range(0, few).boxed().toList());
    }

    @Test
    void theChunkLimitIsCheckedBeforeSplittingFromLengthOverSizeMinusOverlap() {
        VectorStoreService.Limits tenChunks = new VectorStoreService.Limits(100_000, 10, 100, 10, 100, 50);
        VectorStoreService limited = Support.service(fake, storeConfig(), tenChunks);

        // 600 characters, size 100, overlap 50: ceil(600 / 50) = 12 > 10 is refused up front, even though
        // a real split need not reach 12 chunks
        assertThatThrownBy(() -> limited.ingest(ingest("d", "word ".repeat(120), 100, 50)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("about 12 chunks")
                .hasMessageContaining("max-chunks-per-document");
        assertThat(fake.batchSizes()).isEmpty();
        // 500 characters: ceil(500 / 50) = 10 is not above the limit, so the text goes on to the splitter
        assertThat(limited.ingest(ingest("ok", "word ".repeat(100), 100, 50)).chunkCount())
                .isLessThanOrEqualTo(10);
    }

    @Test
    void chunkIdsAreStableAcrossIngests() {
        service.ingest(ingest("kb", "Alpha beta gamma delta."));
        String first = service.search(search("alpha", 10)).matches().get(0).id();
        service.ingest(ingest("kb", "Alpha beta gamma delta, and more."));
        String second = service.search(search("alpha", 10)).matches().get(0).id();

        assertThat(second).isEqualTo(first);
    }

    @Test
    void filtersCompareMetadataAsStringsInEveryStore() {
        seed();
        String query = "refund shipping password";
        // [filter, expected document ids]: the same table runs against every store type
        Object[][] table = {
            {map("priority", "2"), List.of("refund")},
            {map("priority", 2), List.of("refund")},
            {map("priority", 2L), List.of("refund")},
            {map("priority", "1"), List.of("shipping")},
            {map("priority", 1L), List.of("shipping")},
            {map("priority", List.of("1", "3")), List.of("shipping", "password")},
            {map("priority", List.of(1L, 3L)), List.of("shipping", "password")},
            {map("weight", "1.5"), List.of("refund")},
            {map("weight", 1.5f), List.of("refund")},
            {map("weight", 1.5d), List.of("refund")},
            {map("weight", 1), List.of()},
            {map("priority", "02"), List.of()},
            {map("priority", 2.0), List.of()},
            {map("category", 2), List.of()},
            {map("chunkIndex", "0"), List.of("refund", "shipping", "password")},
            {map("chunkIndex", 0), List.of("refund", "shipping", "password")},
            {map("chunkCount", 1L), List.of("refund", "shipping", "password")},
            {map("chunkIndex", 1), List.of()},
            {map("documentId", "refund", "priority", "2"), List.of("refund")},
        };
        for (Object[] row : table) {
            @SuppressWarnings("unchecked")
            Map<String, Object> filter = (Map<String, Object>) row[0];
            assertThat(documentIds(service.search(search(query, filter))))
                    .as("filter %s", filter)
                    .containsExactlyInAnyOrderElementsOf((List<String>) row[1]);
        }
        assertThatThrownBy(() -> service.search(search(query, map("chunkIndex", "first"))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("integer");
    }

    @Test
    void anOrthogonalVectorScoresHalf() {
        service.ingest(ingest("apple", "apple"));
        float[] apple = FakeEmbeddingsServer.embed("apple", 256);
        float[] zebra = FakeEmbeddingsServer.embed("zebra", 256);
        double dot = 0;
        for (int i = 0; i < apple.length; i++) {
            dot += apple[i] * zebra[i];
        }
        assertThat(dot).as("the fixture words are orthogonal").isZero();

        SearchResult result = service.search(search("zebra"));

        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).score()).isCloseTo(0.5, org.assertj.core.data.Offset.offset(1e-4));
    }

    @Test
    void aHugeTextWithATinyChunkSizeFailsBeforeSplitting() {
        String huge = "x ".repeat(2_000_000);
        long start = System.nanoTime();

        assertThatThrownBy(() -> service.ingest(ingest("big", huge, 1, 0)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("chunkSize must be between 50");
        assertThatThrownBy(() -> service.ingest(ingest("big", huge, 49, 0)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("chunkSize");
        assertThatThrownBy(() -> service.ingest(ingest("big", huge, 50, 49)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("max-chunks-per-document")
                .hasMessageContaining("about");
        assertThat(fake.batchSizes()).isEmpty();
        assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(5));
    }

    @Test
    void deleteRemovesOnlyThatDocumentAndAnUnknownIdSucceeds() {
        seed();

        DeleteResult result = service.delete(null, "refund");
        service.delete(null, "refund");
        service.delete(null, "never-ingested");

        assertThat(result.documentId()).isEqualTo("refund");
        assertThat(documentIds(service.search(search("refund shipping password", 10))))
                .containsExactlyInAnyOrder("shipping", "password");
    }

    @Test
    void unicodeTextRoundTripsUnchanged() {
        String text = "Größe: 日本語のテキスト — café ☕ 🚀 \"quotes\" and 'apostrophes' and \\ backslashes\nnew line";

        service.ingest(ingest("uni", text, map("lang", "日本語 ☕")));

        SearchMatch match = service.search(search(text)).matches().get(0);
        assertThat(match.text()).isEqualTo(text);
        assertThat(match.metadata()).containsEntry("lang", "日本語 ☕");
    }

    @Test
    void fileInputsAreDecodedStrictly() {
        VectorStoreService.IngestRequest bytes = new VectorStoreService.IngestRequest(
                null, "f1", null, REFUND.getBytes(StandardCharsets.UTF_8), null, null, null, null, null);
        VectorStoreService.IngestRequest stream = new VectorStoreService.IngestRequest(
                null,
                "f2",
                null,
                new ByteArrayInputStream(("﻿" + SHIPPING).getBytes(StandardCharsets.UTF_8)),
                null,
                null,
                null,
                null,
                null);
        VectorStoreService.IngestRequest latin1 = new VectorStoreService.IngestRequest(
                null,
                "f3",
                null,
                "Größe prüfen".getBytes(StandardCharsets.ISO_8859_1),
                "ISO-8859-1",
                null,
                null,
                null,
                null);

        service.ingest(bytes);
        service.ingest(stream);
        service.ingest(latin1);

        assertThat(service.search(search(SHIPPING)).matches().get(0).text()).isEqualTo(SHIPPING);
        SearchResult latinMatch = service.search(search("Größe prüfen", map("documentId", "f3")));
        assertThat(latinMatch.matches()).extracting(SearchMatch::text).containsExactly("Größe prüfen");
    }

    @Test
    void binaryAndInvalidFilesAreRefusedWithoutEchoingContent() {
        byte[] pdf = "%PDF-1.7\n\0\0binary".getBytes(StandardCharsets.ISO_8859_1);
        byte[] notUtf8 = new byte[] {(byte) 0xC3, (byte) 0x28, 'a', 'b'};
        assertThatThrownBy(() -> service.ingest(
                        new VectorStoreService.IngestRequest(null, "bin", null, pdf, null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("binary");
        assertThatThrownBy(() -> service.ingest(
                        new VectorStoreService.IngestRequest(null, "bin", null, notUtf8, null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("not valid UTF-8");
        assertThatThrownBy(() -> service.ingest(new VectorStoreService.IngestRequest(
                        null, "bin", null, "abc".getBytes(), "no-such-charset", null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("charset");
        assertThatThrownBy(() -> service.ingest(
                        new VectorStoreService.IngestRequest(null, "bin", null, 42, null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("'file'");
    }

    @Test
    void textAndFileInputsAreExclusiveAndRequired() {
        assertThatThrownBy(() -> service.ingest(
                        new VectorStoreService.IngestRequest(null, "d", null, null, null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("Exactly one");
        assertThatThrownBy(() -> service.ingest(new VectorStoreService.IngestRequest(
                        null, "d", "t", "t".getBytes(), null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("Exactly one");
        assertThatThrownBy(() -> service.ingest(ingest("d", "   \n ")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("no text");
        assertThatThrownBy(() -> service.ingest(ingest(" ", "text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("documentId");
        assertThatThrownBy(() -> service.ingest(ingest(null, "text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("documentId");
        assertThatThrownBy(() -> service.ingest(ingest("i".repeat(256), "text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("documentId");
        assertThatThrownBy(() -> service.delete(null, ""))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("documentId");
        assertThatThrownBy(() -> service.search(search("  ")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("query");
    }

    @Test
    void limitsFailLoudlyInsteadOfTruncating() {
        VectorStoreService.Limits tight = new VectorStoreService.Limits(1000, 3, 50, 10, 100, 10);
        VectorStoreService limited = Support.service(fake, storeConfig(), tight);

        assertThatThrownBy(() -> limited.ingest(ingest("d", "a".repeat(1001))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("max-document-bytes");
        assertThatThrownBy(() -> limited.ingest(new VectorStoreService.IngestRequest(
                        null, "d", null, new byte[1001], null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("max-document-bytes");
        assertThatThrownBy(() -> limited.ingest(new VectorStoreService.IngestRequest(
                        null, "d", null, new ByteArrayInputStream(new byte[5000]), null, null, null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("max-document-bytes");
        assertThatThrownBy(() -> limited.ingest(ingest("d", "word ".repeat(150), 100, 0)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("max-chunks-per-document");
        assertThatThrownBy(() -> limited.search(search("q".repeat(51))))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("max-query-length");
        assertThat(limited.ingest(ingest("ok", "word ".repeat(40), 100, 0)).chunkCount())
                .isEqualTo(2);
        assertThat(fake.batchSizes()).isNotEmpty();
    }

    @Test
    void chunksAreSentInBatchesOfTheConfiguredSize() {
        EmbeddingModelConfig model = Support.model(fake);
        model.setBatchSize(7);
        VectorStoreService batched = new VectorStoreService(
                Map.of("fake", model), Map.of("default", storeConfig()), "default", Support.limits());

        IngestResult result = batched.ingest(ingest("big", "word ".repeat(400), 50, 0));

        assertThat(result.chunkCount()).isGreaterThan(20);
        assertThat(fake.batchSizes()).hasSizeGreaterThan(2).allMatch(size -> size <= 7);
        assertThat(fake.batchSizes().stream().mapToInt(Integer::intValue).sum()).isEqualTo(result.chunkCount());
    }

    @Test
    void embeddingFailuresNameModelAndStoreButNotTheProvidersBody() {
        fake.failWith(500, "{\"error\":\"echo SECRET-MARKER-BODY\"}");

        assertThatThrownBy(() -> service.ingest(ingest("d", "SECRET-MARKER-TEXT here")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("model 'fake'")
                .hasMessageContaining("store 'default'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-MARKER"));
        assertThatThrownBy(() -> service.search(search("SECRET-MARKER-QUERY")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("model 'fake'")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("SECRET-MARKER"));
    }

    @Test
    void aWrongNumberOfVectorsIsAnError() {
        fake.dropOneVector();

        assertThatThrownBy(() -> service.ingest(ingest("d", "word ".repeat(100), 100, 0)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("returned");
    }

    @Test
    void vectorsOfTheWrongSizeAreRefusedWhereTheStoreHasAFixedSize() {
        fake.vectorSize(128);

        if (checksDimension()) {
            assertThatThrownBy(() -> service.ingest(ingest("d", "some text")))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("128")
                    .hasMessageContaining("256");
            assertThatThrownBy(() -> service.search(search("some text")))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("dimensions");
        } else {
            assertThat(service.ingest(ingest("d", "some text")).chunkCount()).isEqualTo(1);
        }
    }

    @Test
    void unknownStoresAreRefusedWithTheConfiguredNames() {
        assertThatThrownBy(() -> service.search(new VectorStoreService.SearchRequest("nope", "x", null, null, null)))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("Unknown store")
                .hasMessageContaining("default");
    }

    @Test
    void concurrentIngestsOfOneDocumentLeaveExactlyOneCopy() throws Exception {
        String text = "Concurrent text about parallel replacement. ".repeat(30);
        int chunks = service.ingest(ingest("same", text, 200, 20)).chunkCount();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    service.ingest(ingest("same", text, 200, 20));
                    service.ingest(ingest("doc-" + n, "own text number " + n));
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        SearchResult same = service.search(
                new VectorStoreService.SearchRequest(null, "concurrent text", 100, null, map("documentId", "same")));
        assertThat(same.matches()).hasSize(chunks);
        assertThat(service.search(search("own text number", 100)).matches())
                .extracting(SearchMatch::documentId)
                .filteredOn(id -> id.startsWith("doc-"))
                .hasSize(12)
                .doesNotHaveDuplicates();
    }
}
