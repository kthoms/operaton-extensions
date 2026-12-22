/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.context.Context;

/** The registry lookup outside a command, the lifecycle of registry and plugin, and the config snapshot. */
class GcsRegistryContractTest {

    private static GcsStoreConfig identity() {
        GcsStoreConfig config = new GcsStoreConfig();
        config.setEndpoint("http://127.0.0.1:4443");
        config.setAnonymous(true);
        config.setBucket("docs");
        return config;
    }

    /**
     * Operaton 2.0 and 2.1 return {@code null} from {@code Context.getProcessEngineConfiguration()} outside a
     * command, 2.2 throws {@code IllegalStateException}. Whichever the pinned engine does, the registry ends in
     * the same explicit error; the cause shows which branch ran, so a matrix run covers both.
     */
    @Test
    void currentOutsideACommandFailsLoudlyOnEveryOperatonMinor() {
        Class<?> engineBehaviour;
        try {
            engineBehaviour = Context.getProcessEngineConfiguration() == null ? null : Object.class;
        } catch (IllegalStateException e) {
            engineBehaviour = IllegalStateException.class;
        }
        Class<?> expectedCause = engineBehaviour;

        assertThatThrownBy(GcsStoreRegistry::current)
                .isInstanceOf(GcsConnectorException.class)
                .hasMessageContaining("must run inside a process engine command")
                .satisfies(e -> {
                    if (expectedCause == null) {
                        assertThat(e.getCause())
                                .as("null branch (Operaton 2.0/2.1)")
                                .isNull();
                    } else {
                        assertThat(e.getCause())
                                .as("IllegalStateException branch (Operaton 2.2)")
                                .isInstanceOf(expectedCause);
                    }
                });
    }

    @Test
    void theRegistryKeepsAValidatedSnapshotOfTheConfiguration() {
        GcsStoreConfig config = identity();
        try (GcsStoreRegistry registry = new GcsStoreRegistry(Map.of("s", config), null)) {
            config.setMaxTries(0);
            config.setCredentialsFile("/added/later.json");
            config.setBucket("changed");

            GcsStoreConfig used = registry.store(null).config();
            assertThat(used.getMaxTries()).isEqualTo(4);
            assertThat(used.getCredentialsFile()).isNull();
            assertThat(used.getBucket()).isEqualTo("docs");
            assertThat(used).isNotSameAs(config);
        }
    }

    @Test
    void aPluginClosesOnlyTheRegistryItCreated() {
        GcsStoreRegistry shared = new GcsStoreRegistry(Map.of("s", identity()), null);
        GcsConnectorPlugin borrowing = new GcsConnectorPlugin(shared);
        borrowing.close();
        assertThat(shared.store(null).name())
                .as("the owner's registry is still open")
                .isEqualTo("s");

        GcsConnectorPlugin owning = new GcsConnectorPlugin();
        owning.setStores(Map.of("s", identity()));
        owning.preInit(null);
        GcsStoreRegistry created = owning.getRegistry();
        assertThat(created.store(null).name()).isEqualTo("s");
        owning.close();
        assertThatThrownBy(() -> created.store(null)).hasMessageContaining("closed");

        shared.close();
        assertThatThrownBy(() -> shared.store(null)).hasMessageContaining("closed");
    }

    @Test
    void aPluginThatWasNotInitialisedHasNoRegistry() {
        assertThatThrownBy(() -> new GcsConnectorPlugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised");
    }
}
