/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * HashiCorp Vault in dev mode (in-memory, unsealed, KV version 2 at {@code secret/}), or OpenBao in
 * dev mode, with helpers that administer it through the HTTP API with the root token. The root token
 * {@value #ROOT_TOKEN} is a throwaway value of the test container.
 */
final class VaultContainer extends GenericContainer<VaultContainer> {

    static final String VAULT_IMAGE = "hashicorp/vault:2.2.2";
    static final String OPENBAO_IMAGE = "openbao/openbao:2.4.4";
    static final String ROOT_TOKEN = "root-token-for-tests";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String scheme;
    private HttpClient admin = HttpClient.newHttpClient();

    private VaultContainer(String image, String scheme) {
        super(image);
        this.scheme = scheme;
        withExposedPorts(8200);
    }

    /** Vault in dev mode over http. */
    static VaultContainer vault() {
        VaultContainer container = new VaultContainer(VAULT_IMAGE, "http");
        container.withEnv("VAULT_DEV_ROOT_TOKEN_ID", ROOT_TOKEN);
        container.withEnv("SKIP_SETCAP", "true");
        container.waitingFor(
                Wait.forHttp("/v1/sys/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(60)));
        return container;
    }

    /**
     * Vault in dev mode with TLS: Vault creates a CA and a server certificate for localhost and
     * 127.0.0.1 and writes the CA to {@code /vault/file/vault-ca.pem}.
     */
    static VaultContainer vaultWithTls() {
        VaultContainer container = new VaultContainer(VAULT_IMAGE, "https");
        container.withEnv("VAULT_DEV_ROOT_TOKEN_ID", ROOT_TOKEN);
        container.withEnv("SKIP_SETCAP", "true");
        container.withCommand(
                "server", "-dev", "-dev-tls", "-dev-tls-cert-dir=/vault/file", "-dev-listen-address=0.0.0.0:8200");
        container.waitingFor(Wait.forHttps("/v1/sys/health")
                .allowInsecure()
                .forStatusCode(200)
                .withStartupTimeout(Duration.ofSeconds(60)));
        return container;
    }

    /** OpenBao in dev mode over http. */
    static VaultContainer openBao() {
        VaultContainer container = new VaultContainer(OPENBAO_IMAGE, "http");
        container.withEnv("BAO_DEV_ROOT_TOKEN_ID", ROOT_TOKEN);
        container.withEnv("SKIP_SETCAP", "true");
        container.waitingFor(
                Wait.forHttp("/v1/sys/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(60)));
        return container;
    }

    /** The address the connector uses. */
    String address() {
        return scheme + "://" + getHost() + ":" + getMappedPort(8200);
    }

    /** Uses {@code client} (for example one that trusts the dev TLS CA) for the admin requests. */
    void adminClient(HttpClient client) {
        this.admin = client;
    }

    /** A token connection to this container with the root token. */
    VaultConnectionProperties rootConnection() {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(address());
        config.setToken(ROOT_TOKEN);
        return config;
    }

    /** Enables the Transit engine at {@code transit/} and creates the test keys. */
    VaultContainer withTransitKeys() {
        post("/v1/sys/mounts/transit", Map.of("type", "transit"));
        post("/v1/transit/keys/kyc", Map.of());
        post("/v1/transit/keys/rotating", Map.of());
        post("/v1/transit/keys/derived", Map.of("derived", true));
        post("/v1/transit/keys/signing", Map.of("type", "ed25519"));
        post("/v1/transit/keys/rsa", Map.of("type", "rsa-2048"));
        return this;
    }

    /**
     * Enables AppRole and creates the role {@code name} with a policy that allows the Transit and KV
     * operations; {@code numUses} limits how often one token may be used (0: unlimited).
     *
     * @return the role id and a new secret id
     */
    String[] appRole(String name, int numUses) {
        if (!get("/v1/sys/auth").path("approle/").isObject()) {
            post("/v1/sys/auth/approle", Map.of("type", "approle"));
        }
        post(
                "/v1/sys/policies/acl/connector",
                Map.of(
                        "policy",
                        "path \"transit/*\" { capabilities = [\"update\"] }\n"
                                + "path \"secret/*\" { capabilities = [\"create\", \"read\", \"update\", \"delete\"] }"));
        post(
                "/v1/auth/approle/role/" + name,
                Map.of("token_policies", "connector", "token_ttl", "1h", "token_num_uses", numUses));
        String roleId = get("/v1/auth/approle/role/" + name + "/role-id")
                .path("data")
                .path("role_id")
                .asText();
        String secretId = post("/v1/auth/approle/role/" + name + "/secret-id", Map.of())
                .path("data")
                .path("secret_id")
                .asText();
        return new String[] {roleId, secretId};
    }

    /** Rotates a Transit key; the next encrypt uses the new version. */
    void rotate(String key) {
        post("/v1/transit/keys/" + key + "/rotate", Map.of());
    }

    /** Writes a new version of the KV secret at {@code path} of {@code secret/}. */
    int put(String path, Map<String, Object> data) {
        return post("/v1/secret/data/" + path, Map.of("data", data))
                .path("data")
                .path("version")
                .asInt();
    }

    /** The current data of the KV secret, or {@code null} when it is missing or deleted. */
    JsonNode read(String path) {
        JsonNode answer = request("GET", "/v1/secret/data/" + path, null, true);
        return answer == null ? null : answer.path("data").path("data");
    }

    /** The KV metadata of {@code path}. */
    JsonNode metadata(String path) {
        return get("/v1/secret/metadata/" + path).path("data");
    }

    JsonNode get(String path) {
        return request("GET", path, null, false);
    }

    JsonNode post(String path, Object body) {
        return request("POST", path, body, false);
    }

    /** An admin request with the root token; {@code allow404} returns {@code null} for a 404. */
    JsonNode request(String method, String path, Object body, boolean allow404) {
        return request(method, path, body, allow404, null);
    }

    /** An admin request in a namespace (OpenBao). */
    JsonNode request(String method, String path, Object body, boolean allow404, String namespace) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(address() + path))
                    .header("X-Vault-Token", ROOT_TOKEN)
                    .method(
                            method,
                            body == null
                                    ? HttpRequest.BodyPublishers.noBody()
                                    : HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)));
            if (namespace != null) {
                request.header("X-Vault-Namespace", namespace);
            }
            HttpResponse<String> response = admin.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (allow404 && response.statusCode() == 404) {
                return null;
            }
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException(
                        method + " " + path + " answered " + response.statusCode() + ": " + response.body());
            }
            return response.body().isEmpty() ? MAPPER.createObjectNode() : MAPPER.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + path + " failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(method + " " + path + " interrupted", e);
        }
    }
}
