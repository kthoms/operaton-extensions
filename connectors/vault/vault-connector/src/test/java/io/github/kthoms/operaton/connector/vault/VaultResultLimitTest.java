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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * CFG-9: the ciphertext, signature and HMAC are text that an output mapping stores as a string variable, so each of
 * them is refused above the connection's string-variable-limit, and accepted at it (a class test over the four
 * operations that return such a text).
 */
class VaultResultLimitTest {

    private enum Case {
        ENCRYPT(VaultOperation.ENCRYPT, "/v1/transit/encrypt/k", "ciphertext", inputs("key", "k", "plaintext", "x")),
        REWRAP(
                VaultOperation.REWRAP,
                "/v1/transit/rewrap/k",
                "ciphertext",
                inputs("key", "k", "ciphertext", "vault:v1:abc")),
        SIGN(VaultOperation.SIGN, "/v1/transit/sign/k", "signature", inputs("key", "k", "input", "x")),
        HMAC(VaultOperation.HMAC, "/v1/transit/hmac/k", "hmac", inputs("key", "k", "input", "x"));

        final VaultOperation operation;
        final String path;
        final String result;
        final Map<String, Object> inputs;

        Case(VaultOperation operation, String path, String result, Map<String, Object> inputs) {
            this.operation = operation;
            this.path = path;
            this.result = result;
            this.inputs = inputs;
        }
    }

    private final FakeVault fake = new FakeVault();

    @AfterEach
    void stop() {
        fake.close();
    }

    private VaultRegistry registry(Integer limit) {
        VaultConnectionProperties config = fake.connection();
        if (limit != null) {
            config.setStringVariableLimit(limit);
        }
        return new VaultRegistry(Map.of("default", config), null);
    }

    private void answer(Case c, int length) {
        String text = "vault:v1:" + "A".repeat(length - "vault:v1:".length());
        fake.on(c.path, 200, "{\"data\":{\"" + c.result + "\":\"" + text + "\",\"key_version\":1}}");
    }

    @ParameterizedTest
    @EnumSource(Case.class)
    void aResultAtTheLimitIsReturned(Case c) {
        answer(c, 2000);

        Map<String, Object> result = registry(null).execute(c.operation, c.inputs, (op, name, value) -> {});

        assertThat((String) result.get(c.result)).hasSize(2000);
    }

    @ParameterizedTest
    @EnumSource(Case.class)
    void aResultOneCharacterOverTheLimitFailsClearly(Case c) {
        answer(c, 2001);
        VaultRegistry registry = registry(null);

        assertThatThrownBy(() -> registry.execute(c.operation, c.inputs, (op, name, value) -> {}))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessageStartingWith(c.operation.connectorId() + ": the result '" + c.result
                        + "' has 2001 characters, more than the string-variable-limit of 2000")
                .hasMessageNotContaining("AAAA");
    }

    @ParameterizedTest
    @EnumSource(Case.class)
    void theLimitIsConfigurable(Case c) {
        answer(c, 4000);
        assertThat((String) registry(4000)
                        .execute(c.operation, c.inputs, (op, name, value) -> {})
                        .get(c.result))
                .hasSize(4000);

        answer(c, 101);
        VaultRegistry registry = registry(100);
        assertThatThrownBy(() -> registry.execute(c.operation, c.inputs, (op, name, value) -> {}))
                .hasMessageContaining("has 101 characters, more than the string-variable-limit of 100");
    }
}
