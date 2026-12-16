/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * HashiCorp Vault in dev mode (in-memory, unsealed, KV version 2 at {@code secret/}). The root token is the throwaway
 * value {@value #ROOT_TOKEN}, which Surefire and Failsafe also export as {@code TEST_VAULT_TOKEN}.
 */
final class VaultContainer extends GenericContainer<VaultContainer> {

    static final String IMAGE = "hashicorp/vault:2.2.2";
    static final String ROOT_TOKEN = "root-token-for-tests";

    VaultContainer() {
        super(IMAGE);
        withEnv("VAULT_DEV_ROOT_TOKEN_ID", ROOT_TOKEN);
        withEnv("SKIP_SETCAP", "true");
        withExposedPorts(8200);
        waitingFor(Wait.forHttp("/v1/sys/health").forStatusCode(200).withStartupTimeout(Duration.ofSeconds(60)));
    }

    String address() {
        return "http://" + getHost() + ":" + getMappedPort(8200);
    }

    /** Writes a new version of the secret at {@code path} of the {@code secret/} mount. */
    void put(String path, String dataJson) {
        send("POST", "/v1/secret/data/" + path, "{\"data\":" + dataJson + "}");
    }

    /** Soft-deletes the latest version of the secret at {@code path}. */
    void delete(String path) {
        send("DELETE", "/v1/secret/data/" + path, null);
    }

    private void send(String method, String path, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(address() + path))
                .header("X-Vault-Token", ROOT_TOKEN)
                .method(
                        method,
                        body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response =
                    HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new IllegalStateException(method + " " + path + " answered " + response.statusCode());
            }
        } catch (IOException e) {
            throw new IllegalStateException(method + " " + path + " failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(method + " " + path + " interrupted", e);
        }
    }
}
