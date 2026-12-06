/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.context.Context;

/** The registry lookup outside a command, the lifecycle of registry and plugin, and the config snapshot. */
class AzureBlobRegistryContractTest {

    private static AzureBlobStoreConfig identity() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setAccountName("contosodocs");
        config.setContainer("docs");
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

        assertThatThrownBy(AzureBlobStoreRegistry::current)
                .isInstanceOf(AzureBlobConnectorException.class)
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
        AzureBlobStoreConfig config = identity();
        try (AzureBlobStoreRegistry registry = new AzureBlobStoreRegistry(Map.of("s", config), null)) {
            config.setMaxTries(0);
            config.setAccountKey("added-later");
            config.setContainer("changed");

            AzureBlobStoreConfig used = registry.store(null).config();
            assertThat(used.getMaxTries()).isEqualTo(4);
            assertThat(used.getAccountKey()).isNull();
            assertThat(used.getContainer()).isEqualTo("docs");
            assertThat(used).isNotSameAs(config);
        }
    }

    @Test
    void aPluginClosesOnlyTheRegistryItCreated() {
        AzureBlobStoreRegistry shared = new AzureBlobStoreRegistry(Map.of("s", identity()), null);
        AzureBlobConnectorPlugin borrowing = new AzureBlobConnectorPlugin(shared);
        borrowing.close();
        assertThat(shared.store(null).name())
                .as("the owner's registry is still open")
                .isEqualTo("s");

        AzureBlobConnectorPlugin owning = new AzureBlobConnectorPlugin();
        owning.setStores(Map.of("s", identity()));
        owning.preInit(null);
        AzureBlobStoreRegistry created = owning.getRegistry();
        assertThat(created.store(null).name()).isEqualTo("s");
        owning.close();
        assertThatThrownBy(() -> created.store(null)).hasMessageContaining("closed");

        shared.close();
        assertThatThrownBy(() -> shared.store(null)).hasMessageContaining("closed");
    }

    @Test
    void aPluginThatWasNotInitialisedHasNoRegistry() {
        assertThatThrownBy(() -> new AzureBlobConnectorPlugin().getRegistry())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not initialised");
    }
}
