/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.vectorstore.EmbeddingModelConfig;
import io.github.kthoms.operaton.connector.vectorstore.StoreConfig;
import io.github.kthoms.operaton.connector.vectorstore.VectorStoreException;
import io.github.kthoms.operaton.connector.vectorstore.VectorStorePlugin;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class VectorStoreAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.vector-store.";

    final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(VectorStoreAutoConfiguration.class));

    @Test
    void mapsEveryPropertyOntoThePlugin() {
        runner.withPropertyValues(
                        P + "default-store=kb",
                        P + "max-document-bytes=1000",
                        P + "max-chunks-per-document=50",
                        P + "max-query-length=500",
                        P + "max-search-results=20",
                        P + "default-chunk-size=400",
                        P + "default-chunk-overlap=40",
                        P + "embedding-models.local.provider=openai",
                        P + "embedding-models.local.base-url=http://localhost:11434/v1",
                        P + "embedding-models.local.model=nomic-embed-text",
                        P + "embedding-models.local.api-key=secret",
                        P + "embedding-models.local.dimensions=768",
                        P + "embedding-models.local.timeout=30s",
                        P + "embedding-models.local.max-retries=1",
                        P + "embedding-models.local.batch-size=16",
                        P + "embedding-models.local.tls.ca-certificate=/etc/ca.pem",
                        P + "embedding-models.local.tls.key-store=/etc/client.p12",
                        P + "embedding-models.local.tls.key-store-password=pw",
                        P + "stores.kb.type=pgvector",
                        P + "stores.kb.embedding-model=local",
                        P + "stores.kb.host=db",
                        P + "stores.kb.port=5433",
                        P + "stores.kb.database=vectors",
                        P + "stores.kb.user=vector",
                        P + "stores.kb.password=db-secret",
                        P + "stores.kb.table=articles",
                        P + "stores.kb.dimension=768",
                        P + "stores.kb.create-table=false",
                        P + "stores.kb.use-index=true",
                        P + "stores.kb.index-list-size=50",
                        P + "stores.kb.timeout=15s",
                        P + "stores.kb.ssl-mode=verify-full",
                        P + "stores.kb.ssl-root-cert=/etc/db-ca.pem",
                        P + "stores.kb.ssl-cert=/etc/db-client.crt",
                        P + "stores.kb.ssl-key=/etc/db-client.pk8",
                        P + "stores.kb.ssl-key-password=key-pw",
                        P + "stores.scratch.type=in-memory",
                        P + "stores.scratch.embedding-model=local")
                .run(context -> {
                    assertThat(context).hasSingleBean(VectorStorePlugin.class);
                    VectorStorePlugin plugin = context.getBean(VectorStorePlugin.class);
                    assertThat(plugin.getDefaultStore()).isEqualTo("kb");
                    assertThat(plugin.getMaxDocumentBytes()).isEqualTo(1000);
                    assertThat(plugin.getMaxChunksPerDocument()).isEqualTo(50);
                    assertThat(plugin.getMaxQueryLength()).isEqualTo(500);
                    assertThat(plugin.getMaxSearchResults()).isEqualTo(20);
                    assertThat(plugin.getDefaultChunkSize()).isEqualTo(400);
                    assertThat(plugin.getDefaultChunkOverlap()).isEqualTo(40);
                    EmbeddingModelConfig local = plugin.getEmbeddingModels().get("local");
                    assertThat(local.getBaseUrl()).isEqualTo("http://localhost:11434/v1");
                    assertThat(local.getModel()).isEqualTo("nomic-embed-text");
                    assertThat(local.getApiKey()).isEqualTo("secret");
                    assertThat(local.getDimensions()).isEqualTo(768);
                    assertThat(local.getTimeout()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(local.getMaxRetries()).isEqualTo(1);
                    assertThat(local.getBatchSize()).isEqualTo(16);
                    assertThat(local.getTls().getCaCertificate()).isEqualTo("/etc/ca.pem");
                    assertThat(local.getTls().getKeyStore()).isEqualTo("/etc/client.p12");
                    assertThat(local.getTls().getKeyStorePassword()).isEqualTo("pw");
                    StoreConfig kb = plugin.getStores().get("kb");
                    assertThat(kb.getType()).isEqualTo("pgvector");
                    assertThat(kb.getEmbeddingModel()).isEqualTo("local");
                    assertThat(kb.getHost()).isEqualTo("db");
                    assertThat(kb.getPort()).isEqualTo(5433);
                    assertThat(kb.getDatabase()).isEqualTo("vectors");
                    assertThat(kb.getUser()).isEqualTo("vector");
                    assertThat(kb.getPassword()).isEqualTo("db-secret");
                    assertThat(kb.getTable()).isEqualTo("articles");
                    assertThat(kb.getDimension()).isEqualTo(768);
                    assertThat(kb.getCreateTable()).isFalse();
                    assertThat(kb.getUseIndex()).isTrue();
                    assertThat(kb.getIndexListSize()).isEqualTo(50);
                    assertThat(kb.getTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(kb.getSslMode()).isEqualTo("verify-full");
                    assertThat(kb.getSslRootCert()).isEqualTo("/etc/db-ca.pem");
                    assertThat(kb.getSslCert()).isEqualTo("/etc/db-client.crt");
                    assertThat(kb.getSslKey()).isEqualTo("/etc/db-client.pk8");
                    assertThat(kb.getSslKeyPassword()).isEqualTo("key-pw");
                    assertThat(plugin.getStores().get("scratch").getType()).isEqualTo("in-memory");
                });
    }

    @Test
    void thePluginBuildsItsServiceFromTheMappedValuesWithoutANetworkCall() {
        runner.withPropertyValues(
                        P + "embedding-models.m.model=x",
                        P + "stores.kb.type=pgvector",
                        P + "stores.kb.embedding-model=m",
                        P + "stores.kb.host=unreachable.invalid",
                        P + "stores.kb.database=d",
                        P + "stores.kb.user=u",
                        P + "stores.kb.dimension=8",
                        P + "stores.scratch.embedding-model=m")
                .run(context -> {
                    VectorStorePlugin plugin = context.getBean(VectorStorePlugin.class);
                    plugin.preInit(null);
                    assertThat(plugin.getService().storeNames()).containsExactlyInAnyOrder("kb", "scratch");
                });
    }

    @Test
    void theDefaultsMatchThePlugin() {
        runner.run(context -> {
            VectorStorePlugin plugin = context.getBean(VectorStorePlugin.class);
            assertThat(plugin.getDefaultStore()).isEqualTo("default");
            assertThat(plugin.getMaxDocumentBytes()).isEqualTo(VectorStorePlugin.DEFAULT_MAX_DOCUMENT_BYTES);
            assertThat(plugin.getDefaultChunkSize()).isEqualTo(VectorStorePlugin.DEFAULT_CHUNK_SIZE);
            assertThat(plugin.getStores()).isEmpty();
        });
    }

    @Test
    void invalidValuesFailWhenTheEngineStartsNotSilently() {
        runner.withPropertyValues(
                        P + "embedding-models.m.model=x",
                        P + "stores.default.type=pgvector",
                        P + "stores.default.embedding-model=m",
                        P + "stores.default.host=db",
                        P + "stores.default.database=d",
                        P + "stores.default.user=u",
                        P + "stores.default.dimension=0")
                .run(context -> {
                    VectorStorePlugin plugin = context.getBean(VectorStorePlugin.class);
                    assertThatThrownBy(() -> plugin.preInit(null))
                            .isInstanceOf(VectorStoreException.class)
                            .hasMessageContaining("Store 'default': dimension");
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class Own {
        @Bean
        VectorStorePlugin ownPlugin() {
            VectorStorePlugin plugin = new VectorStorePlugin();
            plugin.setDefaultStore("own");
            return plugin;
        }
    }

    @Test
    void aPluginBeanOfTheApplicationWins() {
        runner.withUserConfiguration(Own.class).run(context -> {
            assertThat(context).hasSingleBean(VectorStorePlugin.class);
            assertThat(context.getBean(VectorStorePlugin.class).getDefaultStore())
                    .isEqualTo("own");
        });
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(VectorStorePlugin.class));
    }
}
