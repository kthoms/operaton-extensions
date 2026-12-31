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
 * The same HTTP API served by OpenBao (the open-source fork of Vault, MPL-2.0): every Transit and KV
 * operation, AppRole, and a namespace (OpenBao has namespaces, Vault only in its Enterprise edition).
 */
@Testcontainers
class OpenBaoIT {

    @Container
    static VaultContainer bao = VaultContainer.openBao();

    private final List<Object> secrets = new ArrayList<>();

    @BeforeAll
    static void setUp() {
        bao.withTransitKeys();
        bao.request("POST", "/v1/sys/namespaces/kyc", Map.of(), false);
        bao.request("POST", "/v1/sys/mounts/transit", Map.of("type", "transit"), false, "kyc");
        bao.request("POST", "/v1/transit/keys/documents", Map.of(), false, "kyc");
    }

    private Map<String, Object> run(
            VaultConnectionProperties config, VaultOperation operation, Map<String, Object> in) {
        return new VaultRegistry(Map.of("bao", config), null)
                .execute(operation, in, (op, name, value) -> secrets.add(value.getValue()));
    }

    @Test
    void everyOperationWorksAgainstOpenBao() {
        VaultConnectionProperties config = bao.rootConnection();
        String ciphertext = (String) run(config, VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "bao"))
                .get("ciphertext");
        run(config, VaultOperation.DECRYPT, inputs("key", "kyc", "ciphertext", ciphertext, "resultVariable", "p"));
        bao.rotate("kyc");
        String rewrapped = (String) run(config, VaultOperation.REWRAP, inputs("key", "kyc", "ciphertext", ciphertext))
                .get("ciphertext");
        String signature = (String) run(config, VaultOperation.SIGN, inputs("key", "signing", "input", "doc"))
                .get("signature");
        Object valid = run(
                        config, VaultOperation.VERIFY, inputs("key", "signing", "input", "doc", "signature", signature))
                .get("valid");
        String hmac = (String) run(config, VaultOperation.HMAC, inputs("key", "kyc", "input", "doc"))
                .get("hmac");
        Object hmacValid = run(config, VaultOperation.VERIFY, inputs("key", "kyc", "input", "doc", "hmac", hmac))
                .get("valid");
        Object version = run(config, VaultOperation.KV_WRITE, inputs("path", "bao/s", "data", Map.of("k", "v1")))
                .get("version");
        run(config, VaultOperation.KV_WRITE, inputs("path", "bao/s", "data", Map.of("k", "v2"), "cas", "1"));
        run(config, VaultOperation.KV_READ, inputs("path", "bao/s", "field", "k", "resultVariable", "k"));
        run(config, VaultOperation.KV_DELETE, inputs("path", "bao/s", "cas", "2"));

        assertThat(secrets).containsExactly("bao", "v2");
        assertThat(rewrapped).startsWith("vault:v2:");
        assertThat(valid).isEqualTo(true);
        assertThat(hmacValid).isEqualTo(true);
        assertThat(version).isEqualTo(1);
        assertThat(bao.read("bao/s")).isNull();
    }

    @Test
    void theNamespaceSelectsTheMountsOfThatNamespace() {
        VaultConnectionProperties inNamespace = bao.rootConnection();
        inNamespace.setNamespace("kyc");
        String ciphertext =
                (String) run(inNamespace, VaultOperation.ENCRYPT, inputs("key", "documents", "plaintext", "ns"))
                        .get("ciphertext");
        run(
                inNamespace,
                VaultOperation.DECRYPT,
                inputs("key", "documents", "ciphertext", ciphertext, "resultVariable", "p"));

        assertThat(secrets).containsExactly("ns");
        assertThatThrownBy(() -> run(
                        bao.rootConnection(),
                        VaultOperation.DECRYPT,
                        inputs("key", "documents", "ciphertext", ciphertext, "resultVariable", "p")))
                .isInstanceOf(VaultApiException.class);
    }

    @Test
    void anAppRoleLogsInAtOpenBao() {
        String[] role = bao.appRole("bao-role", 0);
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(bao.address());
        config.setAuthMethod("approle");
        config.getApprole().setRoleId(role[0]);
        config.getApprole().setSecretId(role[1]);

        assertThat((String) run(config, VaultOperation.HMAC, inputs("key", "kyc", "input", "x"))
                        .get("hmac"))
                .startsWith("vault:v1:");
    }
}
