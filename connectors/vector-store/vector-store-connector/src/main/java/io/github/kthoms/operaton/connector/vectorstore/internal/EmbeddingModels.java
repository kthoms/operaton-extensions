/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.internal;

import dev.langchain4j.http.client.jdk.JdkHttpClientBuilder;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import io.github.kthoms.operaton.connector.vectorstore.EmbeddingModelConfig;
import java.net.http.HttpClient;
import java.util.Map;

/**
 * Builds a LangChain4j {@link EmbeddingModel} from a validated {@link EmbeddingModelConfig}.
 * LangChain4j models are thread-safe and are built once per configured model. Request and response
 * logging of LangChain4j stays off: it would write document text to the log.
 */
public final class EmbeddingModels {

    private EmbeddingModels() {}

    public static EmbeddingModel create(String name, EmbeddingModelConfig config) {
        OpenAiEmbeddingModel.OpenAiEmbeddingModelBuilder builder = OpenAiEmbeddingModel.builder()
                .modelName(config.getModel())
                .dimensions(config.getDimensions())
                .timeout(config.getTimeout())
                .maxRetries(config.getMaxRetries())
                .maxSegmentsPerBatch(config.getBatchSize())
                .logRequests(false)
                .logResponses(false);
        switch (config.providerType()) {
            case OPENAI -> {
                builder.baseUrl(blankToNull(config.getBaseUrl())).apiKey(blankToNull(config.getApiKey()));
            }
            case AZURE_OPENAI -> {
                builder.baseUrl(config.getBaseUrl()).customHeaders(Map.of("api-key", config.getApiKey()));
            }
        }
        if (config.getTls() != null && config.getTls().isConfigured()) {
            HttpClient.Builder http = HttpClient.newBuilder()
                    .sslContext(Tls.sslContext(config.getTls(), "Embedding model '" + name + "': "));
            builder.httpClientBuilder(new JdkHttpClientBuilder().httpClientBuilder(http));
        }
        return builder.build();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
