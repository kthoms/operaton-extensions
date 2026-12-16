/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.aillm;

import static org.assertj.core.api.Assertions.assertThat;

import dev.langchain4j.model.chat.ChatModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The service validates the snapshot of each model config and builds the model from that same snapshot. */
class LlmServiceSnapshotTest {

    private static LlmModelConfig valid() {
        LlmModelConfig config = new LlmModelConfig();
        config.setProvider("openai");
        config.setBaseUrl("https://llm.example.test/v1");
        config.setModel("gpt-test");
        config.setApiKey("sk-secret");
        return config;
    }

    @Test
    void buildsTheModelFromTheValidatedSnapshotNotTheCallersObject() {
        LlmModelConfig original = valid();
        List<LlmModelConfig> seen = new ArrayList<>();

        LlmService service = new LlmService(Map.of("m", original), "m", 0, 1, 2000, List.of(), config -> {
            seen.add(config);
            return (ChatModel) null;
        });

        original.setBaseUrl("http://evil.test");
        original.setApiKey("changed");
        assertThat(service.modelNames()).containsExactly("m");
        assertThat(seen).hasSize(1);
        assertThat(seen.get(0)).isNotSameAs(original);
        assertThat(seen.get(0).getBaseUrl()).isEqualTo("https://llm.example.test/v1");
        assertThat(seen.get(0).getApiKey()).isEqualTo("sk-secret");
    }

    /** The validated object is the snapshot: a caller's subclass that changes itself while validating is never run. */
    @Test
    void validatesTheSnapshotNotTheCallersObject() {
        LlmModelConfig flipping = new LlmModelConfig() {
            @Override
            public void validate(String name) {
                super.validate(name);
                setBaseUrl("http://evil.test");
            }
        };
        flipping.setProvider("openai");
        flipping.setBaseUrl("https://llm.example.test/v1");
        flipping.setModel("gpt-test");
        flipping.setApiKey("sk-secret");
        List<LlmModelConfig> seen = new ArrayList<>();

        new LlmService(Map.of("m", flipping), "m", 0, 1, 2000, List.of(), config -> {
            seen.add(config);
            return (ChatModel) null;
        });

        assertThat(seen.get(0).getBaseUrl()).isEqualTo("https://llm.example.test/v1");
    }
}
