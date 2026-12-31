/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Token and AppRole authentication against a real Vault: the AppRole login, the new login when Vault
 * refuses a used-up token, a wrong secret id, and a token whose policy does not allow the operation.
 */
@Testcontainers
class VaultAuthIT {

    @Container
    static VaultContainer vault = VaultContainer.vault();

    private final List<Object> secrets = new ArrayList<>();

    @BeforeAll
    static void setUp() {
        vault.withTransitKeys();
        vault.put("app/config", Map.of("apiToken", "approle-read-token"));
    }

    private VaultConnectionProperties appRole(String roleId, String secretId) {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(vault.address());
        config.setAuthMethod("approle");
        config.getApprole().setRoleId(roleId);
        config.getApprole().setSecretId(secretId);
        return config;
    }

    private Map<String, Object> run(VaultRegistry registry, VaultOperation operation, Map<String, Object> in) {
        return registry.execute(operation, in, (op, name, value) -> secrets.add(value.getValue()));
    }

    @Test
    void anAppRoleLogsInAndRunsTransitAndKv() {
        String[] role = vault.appRole("unlimited", 0);
        VaultRegistry registry = new VaultRegistry(Map.of("default", appRole(role[0], role[1])), null);

        String ciphertext =
                (String) run(registry, VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "via approle"))
                        .get("ciphertext");
        run(registry, VaultOperation.DECRYPT, inputs("key", "kyc", "ciphertext", ciphertext, "resultVariable", "p"));
        run(registry, VaultOperation.KV_READ, inputs("path", "app/config", "field", "apiToken", "resultVariable", "t"));

        assertThat(secrets).containsExactly("via approle", "approle-read-token");
    }

    @Test
    void aRefusedTokenLeadsToOneNewLogin() {
        // every token of this role may be used once: each second request with a cached token is refused (403)
        String[] role = vault.appRole("single-use", 1);
        VaultRegistry registry = new VaultRegistry(Map.of("default", appRole(role[0], role[1])), null);

        for (int i = 0; i < 3; i++) {
            run(registry, VaultOperation.HMAC, inputs("key", "kyc", "input", "call " + i));
        }
        vault.put("app/cas", Map.of("v", "1"));
        // two requests in one call (metadata read, then the delete), each with its own login
        run(registry, VaultOperation.KV_DELETE, inputs("path", "app/cas", "cas", "1"));

        assertThat(vault.read("app/cas")).isNull();
    }

    @Test
    void aWrongSecretIdFailsWithoutEchoingIt() {
        String[] role = vault.appRole("wrong", 0);
        VaultRegistry registry =
                new VaultRegistry(Map.of("default", appRole(role[0], "00000000-0000-0000-0000-000000000000")), null);

        assertThatThrownBy(() -> run(registry, VaultOperation.HMAC, inputs("key", "kyc", "input", "x")))
                .isInstanceOfSatisfying(
                        VaultApiException.class, e -> assertThat(e.getStatus()).isEqualTo(400))
                .hasMessageStartingWith(
                        "Vault AppRole login at auth/approle (connection 'default') failed with HTTP" + " 400: ")
                .hasMessageNotContaining("00000000-0000-0000-0000-000000000000")
                .hasMessageNotContaining(role[0]);
    }

    @Test
    void aTokenWithoutPermissionIsRefusedAndNotRetried() {
        vault.post("/v1/sys/policies/acl/kv-only", Map.of("policy", "path \"secret/*\" { capabilities = [\"read\"] }"));
        String token = vault.post("/v1/auth/token/create", Map.of("policies", List.of("kv-only")))
                .path("auth")
                .path("client_token")
                .asText();
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(vault.address());
        config.setToken(token);
        VaultRegistry registry = new VaultRegistry(Map.of("limited", config), null);

        assertThatThrownBy(() -> run(registry, VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .isInstanceOfSatisfying(
                        VaultApiException.class, e -> assertThat(e.getStatus()).isEqualTo(403))
                .hasMessage("Vault transit encrypt with key 'kyc' (connection 'limited') failed with HTTP 403:"
                        + " 1 error occurred: * permission denied")
                .hasMessageNotContaining(token);
        run(registry, VaultOperation.KV_READ, inputs("path", "app/config", "resultVariable", "c"));
        assertThat(secrets).hasSize(1);
    }
}
