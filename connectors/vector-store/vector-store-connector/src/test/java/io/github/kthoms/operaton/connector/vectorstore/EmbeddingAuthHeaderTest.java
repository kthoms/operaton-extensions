/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static io.github.kthoms.operaton.connector.vectorstore.Support.ingest;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** How each provider authenticates against the embeddings endpoint, seen by a real HTTP server. */
class EmbeddingAuthHeaderTest {

    private static VectorStoreService service(FakeEmbeddingsServer server, String provider) {
        EmbeddingModelConfig model = Support.model(server);
        model.setProvider(provider);
        model.setApiKey("the-key");
        return new VectorStoreService(
                Map.of("fake", model), Map.of("default", Support.inMemory("fake")), "default", Support.limits());
    }

    @Test
    void azureOpenAiSendsTheApiKeyHeaderAndNoAuthorization() {
        try (FakeEmbeddingsServer server = new FakeEmbeddingsServer()) {
            service(server, "azure-openai").ingest(ingest("d", "some text"));

            assertThat(server.apiKeys()).isNotEmpty().allMatch("the-key"::equals);
            assertThat(server.authorizations()).isNotEmpty().allMatch(String::isEmpty);
        }
    }

    @Test
    void openAiSendsABearerAuthorizationAndNoApiKeyHeader() {
        try (FakeEmbeddingsServer server = new FakeEmbeddingsServer()) {
            service(server, "openai").ingest(ingest("d", "some text"));

            assertThat(server.authorizations()).isNotEmpty().allMatch("Bearer the-key"::equals);
            assertThat(server.apiKeys()).isNotEmpty().allMatch(String::isEmpty);
        }
    }
}
