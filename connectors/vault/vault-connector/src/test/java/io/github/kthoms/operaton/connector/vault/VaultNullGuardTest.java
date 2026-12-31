/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A guard input that is given as {@code null} (an expression that evaluated to nothing) must be refused, never
 * dropped: dropping {@code cas} or {@code versions} would turn a guarded write or delete into an unguarded one.
 * Against the protocol-level fake, which records that no request reached Vault.
 */
class VaultNullGuardTest {

    private final FakeVault fake = new FakeVault();

    @AfterEach
    void stop() {
        fake.close();
    }

    private void run(VaultOperation operation, Map<String, Object> in) {
        new VaultRegistry(Map.of("default", fake.connection()), null).execute(operation, in, (op, name, value) -> {});
    }

    @Test
    void aNullCasOnWriteIsRefusedAndNothingIsSent() {
        assertThatThrownBy(
                        () -> run(VaultOperation.KV_WRITE, inputs("path", "a", "data", Map.of("v", "x"), "cas", null)))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageContaining("vault-kv-write: input 'cas' is given but empty");
        assertThat(fake.requests).isEmpty();
    }

    @Test
    void aNullCasOrVersionsOnDeleteIsRefusedAndNothingIsSent() {
        assertThatThrownBy(() -> run(VaultOperation.KV_DELETE, inputs("path", "a", "cas", null)))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageContaining("vault-kv-delete: input 'cas' is given but empty");
        assertThatThrownBy(() -> run(VaultOperation.KV_DELETE, inputs("path", "a", "versions", null)))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageContaining("vault-kv-delete: input 'versions' is given but empty");
        assertThat(fake.requests).isEmpty();
    }

    @Test
    void aNullErrorCodeIsRefused() {
        assertThatThrownBy(() -> run(
                        VaultOperation.KV_WRITE,
                        inputs("path", "a", "data", Map.of("v", "x"), "cas", "1", "casMismatchErrorCode", null)))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageContaining("input 'casMismatchErrorCode' is given but empty");
        assertThat(fake.requests).isEmpty();
    }
}
