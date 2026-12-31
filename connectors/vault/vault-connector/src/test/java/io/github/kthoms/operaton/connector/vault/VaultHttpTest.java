/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static io.github.kthoms.operaton.connector.vault.EngineSupport.inputs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * The transport rules against a protocol-level fake: deadlines that cover the body (CFG-10), the
 * answer size cap and the nesting limit (SEC-10), headers, redirects, proxy errors.
 */
class VaultHttpTest {

    private final FakeVault fake = new FakeVault();
    private final List<TypedValue> secrets = new ArrayList<>();

    @AfterEach
    void stop() {
        fake.close();
    }

    private Map<String, Object> run(
            VaultConnectionProperties config, VaultOperation operation, Map<String, Object> in) {
        return new VaultRegistry(Map.of("default", config), null)
                .execute(operation, in, (op, name, value) -> secrets.add(value));
    }

    private Map<String, Object> run(VaultOperation operation, Map<String, Object> in) {
        return run(fake.connection(), operation, in);
    }

    @Test
    void sendsTheTokenTheNamespaceAndTheBase64Plaintext() {
        fake.on("/v1/transit/encrypt/kyc", 200, "{\"data\":{\"ciphertext\":\"vault:v1:abc\",\"key_version\":1}}");
        VaultConnectionProperties config = fake.connection();
        config.setNamespace("/team-a/kyc/");

        Map<String, Object> result =
                run(config, VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "Grüße", "context", "c1"));

        assertThat(result).containsEntry("ciphertext", "vault:v1:abc").containsEntry("keyVersion", 1);
        FakeVault.Request request = fake.requests.get(0);
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.headers())
                .containsEntry("X-Vault-Token", "fake-token")
                .containsEntry("X-Vault-Namespace", "team-a/kyc")
                .containsEntry("X-Vault-Request", "true")
                .containsEntry("Content-Type", "application/json");
        assertThat(request.body()).isEqualTo("{\"plaintext\":\"R3LDvMOfZQ==\",\"context\":\"YzE=\"}");
    }

    @Test
    void anAddressWithAPathKeepsIt() {
        fake.on("/gateway/vault/v1/transit/hmac/kyc", 200, "{\"data\":{\"hmac\":\"vault:v1:h\"}}");
        VaultConnectionProperties config = fake.connection();
        config.setAddress(fake.address() + "/gateway/vault/");

        assertThat(run(config, VaultOperation.HMAC, inputs("key", "kyc", "input", "x")))
                .containsEntry("hmac", "vault:v1:h");
    }

    @Test
    void aStalledBodyFailsWithinTheRequestTimeout() {
        fake.on("/v1/transit/encrypt/kyc", FakeVault.stalledBody());
        VaultConnectionProperties config = fake.connection();
        config.setRequestTimeout(Duration.ofMillis(300));
        config.setConnectTimeout(Duration.ofMillis(300));
        long started = System.nanoTime();

        assertThatThrownBy(() -> run(config, VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage("Vault transit encrypt with key 'kyc' (connection 'default'): no complete answer within"
                        + " 300 ms (request-timeout PT0.3S, max-call-duration PT30S)");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void maxCallDurationBoundsAllRequestsOfOneCall() {
        fake.on("/v1/secret/metadata/a", FakeVault.stalledBody());
        VaultConnectionProperties config = fake.connection();
        config.setRequestTimeout(Duration.ofMillis(400));
        config.setConnectTimeout(Duration.ofMillis(400));
        config.setMaxCallDuration(Duration.ofMillis(400));

        assertThatThrownBy(() -> run(config, VaultOperation.KV_DELETE, inputs("path", "a", "cas", "1")))
                .hasMessageStartingWith(
                        "Vault KV metadata read of 'secret/a' (connection 'default'): no complete" + " answer within ");
    }

    @Test
    void anAnswerOverTheCapIsRefused() {
        fake.on(
                "/v1/transit/encrypt/announced",
                200,
                "{\"data\":{\"ciphertext\":\"vault:v1:" + "a".repeat(VaultHttp.MAX_BODY_BYTES) + "\"}}");
        fake.on("/v1/transit/encrypt/chunked", FakeVault.chunked(VaultHttp.MAX_BODY_BYTES));

        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "announced", "plaintext", "x")))
                .hasMessage("Vault transit encrypt with key 'announced' (connection 'default'): the answer is larger"
                        + " than 4194304 bytes");
        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "chunked", "plaintext", "x")))
                .hasMessage("Vault transit encrypt with key 'chunked' (connection 'default'): the answer is larger"
                        + " than 4194304 bytes");
    }

    @Test
    void anAnswerExactlyAtTheCapIsRead() {
        // a KV read: its value goes to a transient variable and has no string-variable-limit
        String prefix = "{\"data\":{\"data\":{\"x\":\"";
        String suffix = "\"},\"metadata\":{\"version\":1}}}";
        int length = VaultHttp.MAX_BODY_BYTES - prefix.length() - suffix.length();
        String body = prefix + "a".repeat(length) + suffix;
        assertThat(body).hasSize(VaultHttp.MAX_BODY_BYTES);
        fake.on("/v1/secret/data/big", 200, body);

        run(VaultOperation.KV_READ, inputs("path", "big", "field", "x", "resultVariable", "v"));

        assertThat((String) secrets.get(0).getValue()).hasSize(length);
    }

    @Test
    void nestingDeeperThanTheLimitIsRefused() {
        // three object levels around the arrays: 61 arrays make the document exactly 64 levels deep
        String limit = "[".repeat(Json.MAX_DEPTH - 3) + "]".repeat(Json.MAX_DEPTH - 3);
        String over = "[".repeat(Json.MAX_DEPTH - 2) + "]".repeat(Json.MAX_DEPTH - 2);
        fake.on("/v1/secret/data/ok", 200, "{\"data\":{\"data\":{\"x\":" + limit + "},\"metadata\":{\"version\":3}}}");
        fake.on("/v1/secret/data/deep", 200, "{\"data\":{\"data\":{\"x\":" + over + "}}}");

        assertThat(run(VaultOperation.KV_READ, inputs("path", "ok", "resultVariable", "v")))
                .containsEntry("version", 3);
        assertThatThrownBy(() -> run(VaultOperation.KV_READ, inputs("path", "deep", "resultVariable", "v")))
                .isInstanceOf(VaultConnectorException.class)
                .hasMessage(
                        "Vault KV read of 'secret/deep' (connection 'default'): the answer (HTTP 200) is not valid JSON or nested deeper than"
                                + " 64 levels (StreamConstraintsException)");
    }

    @Test
    void aProxyErrorPageKeepsTheStatus() {
        fake.on("/v1/transit/encrypt/kyc", 502, "<html>Bad Gateway</html>");

        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .isInstanceOfSatisfying(VaultApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(502);
                    assertThat(e.getErrors()).isEmpty();
                })
                .hasMessage("Vault transit encrypt with key 'kyc' (connection 'default') failed with HTTP 502");
    }

    @Test
    void redirectsAreNotFollowed() {
        fake.on("/v1/transit/encrypt/kyc", exchange -> {
            exchange.getResponseHeaders().set("Location", "http://198.51.100.1/v1/transit/encrypt/kyc");
            exchange.sendResponseHeaders(307, -1);
        });

        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .isInstanceOfSatisfying(
                        VaultApiException.class, e -> assertThat(e.getStatus()).isEqualTo(307));
        assertThat(fake.requests).hasSize(1);
    }

    @Test
    void longErrorTextsAreShortenedAndControlCharactersRemoved() {
        fake.on("/v1/transit/encrypt/kyc", 400, "{\"errors\":[\"1 error occurred:\\n\\t* " + "x".repeat(400) + "\"]}");

        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .hasMessage("Vault transit encrypt with key 'kyc' (connection 'default') failed with HTTP 400: 1 error"
                        + " occurred: * " + "x".repeat(300 - "1 error occurred: * ".length()) + "...");
    }

    @Test
    void aSuccessfulAnswerWithoutTheExpectedFieldFailsLoudly() {
        fake.on("/v1/transit/encrypt/kyc", 200, "{\"data\":{}}");
        fake.on("/v1/transit/verify/kyc", 200, "{\"data\":{\"valid\":\"yes\"}}");
        fake.on("/v1/transit/decrypt/kyc", 200, "{\"data\":{\"plaintext\":\"/w==\"}}");
        fake.on("/v1/secret/data/plain", 200, "{\"data\":{\"metadata\":{}}}");

        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .hasMessage("Vault encrypt (connection 'default'): the answer has no data.ciphertext");
        assertThatThrownBy(() -> run(VaultOperation.VERIFY, inputs("key", "kyc", "input", "x", "hmac", "vault:v1:a")))
                .hasMessage("Vault verify (connection 'default'): the answer has no boolean data.valid");
        assertThatThrownBy(() -> run(
                        VaultOperation.DECRYPT,
                        inputs("key", "kyc", "ciphertext", "vault:v1:a", "resultVariable", "p")))
                .hasMessage("Vault decrypt (connection 'default'): the plaintext is not UTF-8 text; decrypt it with"
                        + " encoding base64 to get the bytes as base64");
        assertThatThrownBy(() -> run(VaultOperation.KV_READ, inputs("path", "plain", "resultVariable", "p")))
                .hasMessage("Vault KV read of 'secret/plain' (connection 'default'): the answer has no data.data"
                        + " object (is the mount a KV version 2 engine?)");
        assertThat(secrets).isEmpty();
    }

    @Test
    void aSuccessfulAnswerWithoutAVersionFailsLoudly() {
        fake.on("/v1/transit/encrypt/kyc", 200, "{\"data\":{\"ciphertext\":\"vault:v1:abc\"}}");
        fake.on("/v1/transit/rewrap/kyc", 200, "{\"data\":{\"ciphertext\":\"vault:v2:abc\",\"key_version\":\"2\"}}");
        fake.on("/v1/transit/sign/kyc", 200, "{\"data\":{\"signature\":\"vault:v1:sig\"}}");
        fake.on("/v1/secret/data/nometa", 200, "{\"data\":{\"data\":{\"x\":\"y\"},\"metadata\":{}}}");

        assertThatThrownBy(() -> run(VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .hasMessage("Vault encrypt (connection 'default'): the answer has no data.key_version");
        assertThatThrownBy(() -> run(VaultOperation.REWRAP, inputs("key", "kyc", "ciphertext", "vault:v1:a")))
                .hasMessage("Vault rewrap (connection 'default'): the answer has no data.key_version");
        assertThatThrownBy(() -> run(VaultOperation.SIGN, inputs("key", "kyc", "input", "x")))
                .hasMessage("Vault sign (connection 'default'): the answer has no data.key_version");
        assertThatThrownBy(() -> run(VaultOperation.KV_READ, inputs("path", "nometa", "resultVariable", "p")))
                .hasMessage("Vault KV read of 'secret/nometa' (connection 'default'): the answer has no"
                        + " data.metadata.version");
        assertThat(secrets).isEmpty();
    }

    @Test
    void anUnreadableWriteConfirmationLeavesTheVersionUnset() {
        fake.on("/v1/secret/data/w", 200, "this is not json");
        fake.on("/v1/secret/data/big", FakeVault.chunked(VaultHttp.MAX_BODY_BYTES));

        assertThat(run(VaultOperation.KV_WRITE, inputs("path", "w", "data", Map.of("a", "b"))))
                .containsEntry("version", null);
        assertThat(run(VaultOperation.KV_WRITE, inputs("path", "big", "data", Map.of("a", "b"))))
                .containsEntry("version", null);
    }

    @Test
    void anUnreachableVaultIsReportedAndAWriteMayHaveHappened() {
        VaultConnectionProperties config = fake.connection();
        config.setAddress("http://127.0.0.1:1");

        assertThatThrownBy(() -> run(config, VaultOperation.ENCRYPT, inputs("key", "kyc", "plaintext", "x")))
                .hasMessageStartingWith(
                        "Vault transit encrypt with key 'kyc' (connection 'default') cannot reach" + " Vault: ")
                .hasMessageEndingWith(" (check the address, the network and TLS)");
        assertThatThrownBy(() -> run(config, VaultOperation.KV_WRITE, inputs("path", "w", "data", Map.of("a", "b"))))
                .hasMessageEndingWith(
                        "; the KV write of 'secret/w' may or may not have been applied (a job retry" + " repeats it)");
    }
}
