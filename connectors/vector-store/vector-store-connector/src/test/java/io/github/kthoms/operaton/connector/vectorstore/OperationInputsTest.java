/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The accepted forms of the operation inputs (string-typed numbers and booleans, as expressions and
 * fields produce them), the output shape and the boundaries, on a real in-memory store and the local
 * embeddings server. {@code MessageHygieneTest} covers the refusals; this covers what must still work.
 */
class OperationInputsTest {

    static FakeEmbeddingsServer fake;

    VectorStoreService service;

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
        service = Support.service(fake, Support.inMemory("fake"), Support.limits());
    }

    private Map<String, Object> ingestText(String id, String text, Object... more) {
        Map<String, Object> inputs = Support.map("documentId", id, "text", text);
        inputs.putAll(Support.map(more));
        return VectorStoreOperation.INGEST.execute(inputs, service, null, null);
    }

    @Test
    void stringTypedNumbersAndBooleansAreAccepted() {
        Map<String, Object> out = ingestText(
                "d",
                "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau",
                "chunkSize",
                " 50 ",
                "chunkOverlap",
                "5",
                "replace",
                " TRUE ");
        assertThat((Integer) out.get("chunkCount")).isGreaterThan(1);
        assertThat(out).containsEntry("documentId", "d").containsEntry("embeddingModel", "fake");

        Map<String, Object> found = VectorStoreOperation.SEARCH.execute(
                Support.map("query", "alpha beta", "maxResults", "2", "minScore", "0.5"), service, null, null);
        assertThat((List<?>) found.get("matches")).hasSize(2);
        assertThat((List<?>) found.get("texts")).hasSize(2);
        assertThat(found).containsEntry("matchCount", 2).containsEntry("embeddingModel", "fake");
    }

    @Test
    void replaceFalseAsAStringKeepsTheEarlierChunksBeyondTheNewText() {
        String longer = "one two three four five six seven eight nine ten ".repeat(6);
        int many = (Integer)
                ingestText("d", longer, "chunkSize", 50, "chunkOverlap", 0).get("chunkCount");
        ingestText("d", "one two three", "replace", "false");
        Map<String, Object> kept =
                VectorStoreOperation.SEARCH.execute(Support.map("query", "one", "maxResults", 50), service, null, null);
        assertThat(kept).containsEntry("matchCount", many);

        ingestText("d", "one two three", "replace", " TRUE ");
        Map<String, Object> replaced =
                VectorStoreOperation.SEARCH.execute(Support.map("query", "one", "maxResults", 50), service, null, null);
        assertThat(replaced).containsEntry("matchCount", 1);
    }

    @Test
    void numbersOfAnyIntegralTypeAreAcceptedAndOutOfRangeLongsAreRefused() {
        ingestText("a", "one two three", "chunkSize", (short) 50, "chunkOverlap", (byte) 1);
        ingestText("b", "one two three", "chunkSize", 50L, "chunkOverlap", 1L);
        assertThatThrownBy(() -> ingestText("c", "one two three", "chunkSize", Long.MAX_VALUE))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("chunkSize")
                .hasMessageContaining("out of range");
        assertThatThrownBy(() -> ingestText("c", "one two three", "chunkSize", 12.5))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("must be an integer");
    }

    @Test
    void minScoreBoundariesAndNonFiniteValues() {
        ingestText("d", "refund damaged goods");
        // 0 and 1 are the legal boundaries; an identical text scores 1
        assertThat(VectorStoreOperation.SEARCH
                        .execute(Support.map("query", "refund damaged goods", "minScore", 1), service, null, null)
                        .get("matchCount"))
                .isEqualTo(1);
        assertThat(VectorStoreOperation.SEARCH
                        .execute(Support.map("query", "unrelated xyz", "minScore", 0), service, null, null)
                        .get("matchCount"))
                .isEqualTo(1);
        for (Object bad : new Object[] {Double.NaN, Double.POSITIVE_INFINITY, "NaN", "Infinity", "abc", -0.01, 1.01}) {
            assertThatThrownBy(() -> VectorStoreOperation.SEARCH.execute(
                            Support.map("query", "x", "minScore", bad), service, null, null))
                    .as("minScore %s", bad)
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("minScore");
        }
    }

    @Test
    void nullAndBlankInputsCountAsAbsent() {
        Map<String, Object> inputs = Support.map("documentId", "d", "text", "one two", "store", " ", "charset", null);
        inputs.put("chunkSize", null);
        inputs.put("metadata", null);
        assertThat(VectorStoreOperation.INGEST.execute(inputs, service, null, null))
                .containsEntry("chunkCount", 1);
        // a blank documentId is as good as none
        assertThatThrownBy(() -> ingestText(" ", "text")).isInstanceOf(VectorStoreException.class);
    }

    @Test
    void deleteReturnsTheIdAndRemovesTheChunks() {
        ingestText("d", "one two three");
        assertThat(VectorStoreOperation.DELETE.execute(Support.map("documentId", "d"), service, null, null))
                .containsExactly(Map.entry("documentId", "d"));
        assertThat(VectorStoreOperation.SEARCH
                        .execute(Support.map("query", "one"), service, null, null)
                        .get("matchCount"))
                .isEqualTo(0);
    }

    @Test
    void everyOperationRefusesTheInputsOfTheOthersAndCredentialLookalikes() {
        assertThatThrownBy(() -> VectorStoreOperation.DELETE.execute(
                        Support.map("documentId", "d", "text", "x"), service, null, null))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("Unknown input parameter 'text'");
        assertThatThrownBy(() -> VectorStoreOperation.SEARCH.execute(
                        Support.map("query", "x", "documentId", "d"), service, null, null))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("documentId");
        for (String name : new String[] {"api-key", "API_KEY", "apiKey", "dbPassword", "client-Secret"}) {
            assertThatThrownBy(() -> VectorStoreOperation.SEARCH.execute(
                            Support.map("query", "x", name, "hunter2"), service, null, null))
                    .as(name)
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("credentials")
                    .hasMessageNotContaining("hunter2");
        }
    }

    @Test
    void aResultVariableNeedsAProcessExecution() {
        assertThatThrownBy(() -> VectorStoreOperation.INGEST.execute(
                        Support.map("documentId", "d", "text", "one two", "resultVariable", "v"), service, null, null))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("resultVariable");
    }
}
