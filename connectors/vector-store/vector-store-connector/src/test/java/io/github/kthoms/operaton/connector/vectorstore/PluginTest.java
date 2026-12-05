/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/** The plugin: start-up validation, lookup, one service per engine. */
class PluginTest {

    @Test
    void anInvalidConfigurationStopsTheEngineFromStarting() {
        VectorStorePlugin plugin = new VectorStorePlugin();
        plugin.addEmbeddingModel("fake", new EmbeddingModelConfig());
        plugin.addStore("default", Support.inMemory("fake"));

        assertThatThrownBy(() -> TestEngines.build("vs-invalid-config", plugin))
                .hasStackTraceContaining("Embedding model 'fake': model is required");
    }

    @Test
    void anEngineWithoutTheConfiguredStoresDoesNotStart() {
        VectorStorePlugin plugin = new VectorStorePlugin();

        assertThatThrownBy(() -> TestEngines.build("vs-no-store", plugin))
                .hasStackTraceContaining("No vector store is configured");
    }

    @Test
    void invalidLimitsStopTheEngineFromStarting() {
        try (FakeEmbeddingsServer fake = new FakeEmbeddingsServer()) {
            for (java.util.function.Consumer<VectorStorePlugin> change :
                    java.util.List.<java.util.function.Consumer<VectorStorePlugin>>of(
                            p -> p.setMaxDocumentBytes(0),
                            p -> p.setMaxDocumentBytes(-1),
                            p -> p.setMaxChunksPerDocument(0),
                            p -> p.setMaxQueryLength(0),
                            p -> p.setMaxSearchResults(0),
                            p -> p.setMaxSearchResults(1001),
                            p -> p.setDefaultChunkSize(0),
                            p -> p.setDefaultChunkOverlap(-1),
                            p -> p.setDefaultChunkOverlap(1000))) {
                VectorStorePlugin plugin = TestEngines.plugin(fake);
                change.accept(plugin);
                assertThatThrownBy(() -> TestEngines.build("vs-limits", plugin)).hasStackTraceContaining("must be");
            }
        }
    }

    @Test
    void enginesDoNotShareTheirStores() {
        try (FakeEmbeddingsServer fake = new FakeEmbeddingsServer()) {
            ProcessEngine first = TestEngines.build("vs-first", TestEngines.plugin(fake));
            ProcessEngine second = TestEngines.build("vs-second", TestEngines.plugin(fake));
            try {
                VectorStoreService a = VectorStorePlugin.serviceOf(
                        (ProcessEngineConfigurationImpl) first.getProcessEngineConfiguration());
                VectorStoreService b = VectorStorePlugin.serviceOf(
                        (ProcessEngineConfigurationImpl) second.getProcessEngineConfiguration());
                a.ingest(Support.ingest("doc", "pelican text"));

                assertThat(a.search(Support.search("pelican")).matches()).hasSize(1);
                assertThat(b.search(Support.search("pelican")).matches()).isEmpty();
            } finally {
                first.close();
                second.close();
            }
        }
    }

    @Test
    void theServiceIsFoundInsideACompositePlugin() {
        try (FakeEmbeddingsServer fake = new FakeEmbeddingsServer()) {
            VectorStorePlugin plugin = TestEngines.plugin(fake);
            ProcessEngine engine = TestEngines.build("vs-composite", null);
            try {
                ProcessEngineConfigurationImpl configuration =
                        (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
                CompositeProcessEnginePlugin composite = new CompositeProcessEnginePlugin(plugin);
                configuration.getProcessEnginePlugins().add(composite);
                plugin.preInit(configuration);

                assertThat(VectorStorePlugin.serviceOf(configuration).storeNames())
                        .containsExactly("default");
            } finally {
                engine.close();
            }
        }
    }

    @Test
    void anEngineWithoutThePluginExplainsWhatToRegister() {
        ProcessEngine engine = TestEngines.build("vs-without-plugin", null);
        try {
            assertThatThrownBy(() -> VectorStorePlugin.serviceOf(
                            (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration()))
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("VectorStorePlugin");
            assertThatThrownBy(() -> VectorStorePlugin.serviceOf(null)).isInstanceOf(VectorStoreException.class);
            assertThatThrownBy(() -> new VectorStorePlugin().getService())
                    .isInstanceOf(VectorStoreException.class)
                    .hasMessageContaining("not been initialized");
        } finally {
            engine.close();
        }
    }

    @Test
    void laterChangesToTheConfigurationDoNotReachARunningEngine() {
        try (FakeEmbeddingsServer fake = new FakeEmbeddingsServer()) {
            VectorStorePlugin plugin = TestEngines.plugin(fake);
            ProcessEngine engine = TestEngines.build("vs-copy", plugin);
            try {
                plugin.getStores().get("default").setType("pgvector");
                plugin.setStores(Map.of());

                VectorStoreService service = VectorStorePlugin.serviceOf(
                        (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());
                assertThat(service.ingest(Support.ingest("d", "text")).chunkCount())
                        .isEqualTo(1);
            } finally {
                engine.close();
            }
        }
    }
}
