/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Non-default mounts against a real Vault: Transit at a nested mount ({@code transit-eu/kyc}), KV
 * version 2 at {@code kv/team-a}, and AppRole at {@code approle-kyc} (TEST-5).
 */
@Testcontainers
class VaultMountsIT {

    @Container
    static VaultContainer vault = VaultContainer.vault();

    private final List<Object> secrets = new ArrayList<>();

    @BeforeAll
    static void setUp() {
        vault.post("/v1/sys/mounts/transit-eu/kyc", Map.of("type", "transit"));
        vault.post("/v1/transit-eu/kyc/keys/docs", Map.of());
        vault.post("/v1/sys/mounts/kv/team-a", Map.of("type", "kv", "options", Map.of("version", "2")));
        vault.post("/v1/sys/auth/approle-kyc", Map.of("type", "approle"));
        vault.post(
                "/v1/sys/policies/acl/mounts",
                Map.of(
                        "policy",
                        "path \"transit-eu/kyc/*\" { capabilities = [\"update\"] }\n"
                                + "path \"kv/team-a/*\" { capabilities = [\"create\", \"read\", \"update\"] }"));
        vault.post(
                "/v1/auth/approle-kyc/role/kyc",
                Map.of("token_policies", "mounts", "token_ttl", "1h", "token_num_uses", 0));
    }

    private VaultConnectionProperties mounts() {
        VaultConnectionProperties config = vault.rootConnection();
        config.setTransitMount("transit-eu/kyc");
        config.setKvMount("kv/team-a");
        return config;
    }

    private Map<String, Object> run(VaultRegistry registry, VaultOperation operation, Map<String, Object> in) {
        return registry.execute(operation, in, (op, name, value) -> secrets.add(value.getValue()));
    }

    private void roundTrip(VaultRegistry registry, String path) {
        String ciphertext = (String) run(registry, VaultOperation.ENCRYPT, inputs("key", "docs", "plaintext", "n-123"))
                .get("ciphertext");
        run(registry, VaultOperation.DECRYPT, inputs("key", "docs", "ciphertext", ciphertext, "resultVariable", "p"));
        Object written = run(registry, VaultOperation.KV_WRITE, inputs("path", path, "data", Map.of("k", "v")))
                .get("version");
        Object read = run(registry, VaultOperation.KV_READ, inputs("path", path, "field", "k", "resultVariable", "r"))
                .get("version");

        assertThat(secrets).containsExactly("n-123", "v");
        assertThat(written).isEqualTo(1);
        assertThat(read).isEqualTo(1);
    }

    @Test
    void transitAndKvWorkAtNestedNonDefaultMounts() {
        roundTrip(new VaultRegistry(Map.of("default", mounts()), null), "partners/acme");

        // the data is at the configured mounts and not below the default ones
        assertThat(vault.get("/v1/kv/team-a/data/partners/acme")
                        .path("data")
                        .path("data")
                        .path("k")
                        .asText())
                .isEqualTo("v");
    }

    @Test
    void appRoleAtANonDefaultAuthMountLogsInAndRunsTheOperations() {
        String roleId = vault.get("/v1/auth/approle-kyc/role/kyc/role-id")
                .path("data")
                .path("role_id")
                .asText();
        String secretId = vault.post("/v1/auth/approle-kyc/role/kyc/secret-id", Map.of())
                .path("data")
                .path("secret_id")
                .asText();
        VaultConnectionProperties config = mounts();
        config.setToken(null);
        config.setAuthMethod("approle");
        config.getApprole().setAuthMount("approle-kyc");
        config.getApprole().setRoleId(roleId);
        config.getApprole().setSecretId(secretId);

        roundTrip(new VaultRegistry(Map.of("default", config), null), "partners/via-approle");
    }
}
