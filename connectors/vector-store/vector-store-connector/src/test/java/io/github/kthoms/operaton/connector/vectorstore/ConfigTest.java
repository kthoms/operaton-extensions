/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Every configurable value is validated, and bad values fail with the name of the property. */
class ConfigTest {

    private static EmbeddingModelConfig model() {
        EmbeddingModelConfig config = new EmbeddingModelConfig();
        config.setModel("text-embedding-3-small");
        return config;
    }

    private static StoreConfig pg() {
        StoreConfig config = new StoreConfig();
        config.setType("pgvector");
        config.setHost("db");
        config.setDatabase("vectors");
        config.setUser("vector");
        config.setDimension(256);
        return config;
    }

    private static void modelFails(Consumer<EmbeddingModelConfig> change, String expected) {
        EmbeddingModelConfig config = model();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("m"))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("Embedding model 'm'")
                .hasMessageContaining(expected);
    }

    private static void storeFails(Consumer<StoreConfig> change, String expected) {
        StoreConfig config = pg();
        change.accept(config);
        assertThatThrownBy(() -> config.validate("s"))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("Store 's'")
                .hasMessageContaining(expected);
    }

    @Test
    void validDefaultsPass() {
        assertThatCode(() -> model().validate("m")).doesNotThrowAnyException();
        assertThatCode(() -> pg().validate("s")).doesNotThrowAnyException();
        assertThatCode(() -> new StoreConfig().validate("s")).doesNotThrowAnyException();
    }

    @Test
    void embeddingModelValuesAreChecked() {
        modelFails(c -> c.setProvider("bedrock"), "provider");
        modelFails(c -> c.setProvider(null), "provider");
        modelFails(c -> c.setModel(" "), "model is required");
        modelFails(c -> c.setModel(null), "model is required");
        modelFails(c -> c.setProvider("azure-openai"), "base-url is required");
        modelFails(
                c -> {
                    c.setProvider("azure-openai");
                    c.setBaseUrl("https://x.openai.azure.com/openai/v1");
                },
                "api-key is required");
        modelFails(c -> c.setBaseUrl("ftp://host"), "base-url must be an http(s) URL");
        modelFails(c -> c.setDimensions(0), "dimensions");
        modelFails(c -> c.setDimensions(-3), "dimensions");
        modelFails(c -> c.setTimeout(Duration.ZERO), "timeout");
        modelFails(c -> c.setTimeout(Duration.ofSeconds(-1)), "timeout");
        modelFails(c -> c.setTimeout(null), "timeout");
        modelFails(c -> c.setMaxRetries(-1), "max-retries");
        modelFails(c -> c.setMaxRetries(11), "max-retries");
        modelFails(c -> c.setMaxRetries(null), "max-retries");
        modelFails(c -> c.setBatchSize(0), "batch-size");
        modelFails(c -> c.setBatchSize(2049), "batch-size");
        modelFails(c -> c.setBatchSize(null), "batch-size");
        modelFails(
                c -> {
                    c.getTls().setTrustStore("a.p12");
                    c.getTls().setTrustStorePassword("x");
                    c.getTls().setCaCertificate("a.pem");
                },
                "either trust-store or ca-certificate");
        modelFails(c -> c.getTls().setKeyStore("k.p12"), "key-store-password");
        modelFails(c -> c.getTls().setTrustStore("t.p12"), "trust-store-password");
    }

    @Test
    void azureNeedsAKeyButOpenAiCompatibleEndpointsDoNot() {
        EmbeddingModelConfig local = model();
        local.setBaseUrl("http://localhost:11434/v1");
        assertThatCode(() -> local.validate("local")).doesNotThrowAnyException();
    }

    @Test
    void storeValuesAreChecked() {
        storeFails(c -> c.setType("redis"), "type");
        storeFails(c -> c.setEmbeddingModel(" "), "embedding-model");
        storeFails(c -> c.setHost(null), "host is required");
        storeFails(c -> c.setDatabase(" "), "database is required");
        storeFails(c -> c.setUser(null), "user is required");
        storeFails(c -> c.setPort(0), "port");
        storeFails(c -> c.setPort(65536), "port");
        storeFails(c -> c.setPort(null), "port");
        for (String table : new String[] {"a-b", "a b", "1a", "a;b", "a\"b", "a.b", "", "t".repeat(64), "t'x"}) {
            storeFails(c -> c.setTable(table), "table");
        }
        storeFails(c -> c.setTable(null), "table");
        storeFails(c -> c.setDimension(null), "dimension");
        storeFails(c -> c.setDimension(0), "dimension");
        storeFails(c -> c.setDimension(-1), "dimension");
        storeFails(c -> c.setDimension(16001), "dimension");
        storeFails(
                c -> {
                    c.setUseIndex(true);
                    c.setDimension(3072);
                },
                "use-index");
        storeFails(c -> c.setIndexListSize(0), "index-list-size");
        storeFails(c -> c.setTimeout(Duration.ZERO), "timeout");
        storeFails(c -> c.setTimeout(Duration.ofSeconds(-5)), "timeout");
        storeFails(c -> c.setTimeout(Duration.ofHours(2)), "timeout");
        storeFails(c -> c.setTimeout(null), "timeout");
        storeFails(c -> c.setSslMode("always"), "ssl-mode");
        storeFails(c -> c.setSslCert("c.crt"), "ssl-cert and ssl-key");
        storeFails(c -> c.setSslKey("c.key"), "ssl-cert and ssl-key");
    }

    @Test
    void limitsAreChecked() {
        for (int[] bad : new int[][] {
            {0, 1, 1, 1, 1, 0},
            {1, 0, 1, 1, 1, 0},
            {1, 1, 0, 1, 1, 0},
            {1, 1, 1, 0, 1, 0},
            {1, 1, 1, 1, 0, 0},
            {1, 1, 1, 1, 5, -1},
            {1, 1, 1, 1, 5, 5},
            {-1, 1, 1, 1, 1, 0},
            {1, 100_001, 1, 1, 1, 0},
            {1, 1, 1, 1001, 1, 0},
            {1, 1, 1, 1, 20_001, 0},
            {200 * 1024 * 1024, 1, 1, 1, 1, 0}
        }) {
            assertThatThrownBy(() ->
                            new VectorStoreService.Limits(bad[0], bad[1], bad[2], bad[3], bad[4], bad[5]).validate())
                    .isInstanceOf(VectorStoreException.class);
        }
        assertThatCode(() -> Support.limits().validate()).doesNotThrowAnyException();
    }

    @Test
    void theServiceChecksReferencesAndRefusesAnEmptyConfiguration() {
        StoreConfig store = Support.inMemory("missing");
        assertThatThrownBy(
                        () -> new VectorStoreService(Map.of("m", model()), Map.of("s", store), "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("embedding-model 'missing' is not configured");
        assertThatThrownBy(() -> new VectorStoreService(Map.of("m", model()), Map.of(), "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("No vector store is configured");
        assertThatThrownBy(() ->
                        new VectorStoreService(Map.of(), Map.of("s", Support.inMemory("m")), "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("not configured");
        Map<String, StoreConfig> nullConfig = new java.util.HashMap<>();
        nullConfig.put("s", null);
        assertThatThrownBy(() -> new VectorStoreService(Map.of("m", model()), nullConfig, "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("has no configuration");
    }

    @Test
    void anInvalidTlsFileFailsAtStartNotAtTheFirstCall() {
        EmbeddingModelConfig config = model();
        config.getTls().setTrustStore("/does/not/exist.p12");
        config.getTls().setTrustStorePassword("x");
        assertThatThrownBy(() -> new VectorStoreService(
                        Map.of("m", config), Map.of("s", Support.inMemory("m")), "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("tls.trust-store");
        EmbeddingModelConfig wrongPassword = model();
        wrongPassword.getTls().setTrustStore(Support.resource("tls/trust.p12").toString());
        wrongPassword.getTls().setTrustStorePassword("wrong");
        assertThatThrownBy(() -> new VectorStoreService(
                        Map.of("m", wrongPassword), Map.of("s", Support.inMemory("m")), "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("wrong path or password");
        EmbeddingModelConfig notPem = model();
        notPem.getTls().setCaCertificate(Support.resource("tls/client.p12").toString());
        assertThatThrownBy(() -> new VectorStoreService(
                        Map.of("m", notPem), Map.of("s", Support.inMemory("m")), "s", Support.limits()))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("tls.ca-certificate");
    }

    @Test
    void secretsAreMaskedInToString() {
        EmbeddingModelConfig config = model();
        config.setApiKey("sk-very-secret");
        config.getTls().setKeyStorePassword("kspw-secret");
        config.getTls().setTrustStorePassword("tspw-secret");
        StoreConfig store = pg();
        store.setPassword("db-secret");
        store.setSslKeyPassword("key-secret");

        assertThat(config.toString()).doesNotContain("sk-very-secret", "kspw-secret", "tspw-secret");
        assertThat(store.toString()).doesNotContain("db-secret", "key-secret");
        assertThat(config.toString()).contains("****");
        assertThat(store.toString()).contains("****");
    }

    @Test
    void copiesDoNotShareTheTlsBean() {
        EmbeddingModelConfig original = model();
        original.getTls().setCaCertificate("a.pem");
        EmbeddingModelConfig copy = new EmbeddingModelConfig(original);

        original.getTls().setCaCertificate("b.pem");

        assertThat(copy.getTls().getCaCertificate()).isEqualTo("a.pem");
    }
}
