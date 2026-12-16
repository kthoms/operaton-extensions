/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Reads a secret from the KV version 2 secrets engine of HashiCorp Vault: the name {@code crm/api-token} is the key
 * {@code api-token} of the secret at the path {@code crm}, read with {@code GET /v1/<kv-mount>/data/crm} (the
 * latest version). A name needs at least two segments.
 *
 * <p>Answers: 200 with the key gives the value; 200 without the key and a 404 without errors (no secret, or the
 * latest version is deleted) mean "not held by this provider"; a 404 with errors (an unknown mount) throws; 403 with Kubernetes auth (or a token file) logs in once more (reads the file again) and repeats the read once;
 * every other answer, a transport failure or a malformed body throws. API:
 * https://developer.hashicorp.com/vault/api-docs/secret/kv/kv-v2#read-secret-version
 *
 * <p>Thread-safe.
 */
public final class VaultSecretProvider implements SecretProvider {

    private final VaultConfig config;
    private final VaultHttp http;
    private final VaultAuthenticator authenticator;

    /**
     * Creates the provider.
     *
     * @param config the validated settings
     */
    public VaultSecretProvider(VaultConfig config) {
        this(config, System::nanoTime);
    }

    VaultSecretProvider(VaultConfig config, LongSupplier nanoClock) {
        this.config = config;
        this.http = new VaultHttp(config.address(), config.requestTimeout());
        this.authenticator = new VaultAuthenticator(config, http, nanoClock);
    }

    @Override
    public String id() {
        return "vault";
    }

    @Override
    public Lookup lookup(SecretName name) {
        List<String> segments = name.segments();
        if (segments.size() < 2) {
            return Lookup.missing("vault needs a name of the form <path>/<key>");
        }
        String path = String.join("/", segments.subList(0, segments.size() - 1));
        String key = segments.get(segments.size() - 1);
        String location = config.kvMount() + "/" + path;
        String what = "reading '" + location + "'";

        String token = authenticator.token();
        VaultHttp.Answer answer = http.get("v1/" + config.kvMount() + "/data/" + path, token, what);
        if (answer.status() == 403 && authenticator.canRenew()) {
            authenticator.invalidate(token);
            answer = http.get("v1/" + config.kvMount() + "/data/" + path, authenticator.token(), what);
        }
        return switch (answer.status()) {
            case 200 -> read(name, answer.body(), location, key);
            case 404 -> missing(name, answer, location, what);
            case 403 ->
                throw new SecretsProviderException("Secret '" + name + "': Vault denied " + what
                        + " (HTTP 403; check the token or role and its policy)" + answer.errors());
            default ->
                throw new SecretsProviderException("Secret '" + name + "': Vault answered HTTP " + answer.status()
                        + " for " + what + answer.errors());
        };
    }

    /**
     * A 404 without errors is a missing secret, or one whose latest version is deleted; a 404 with errors ("no
     * handler for route") means the mount does not exist, a configuration error that must not look like a missing
     * secret.
     */
    private static Lookup missing(SecretName name, VaultHttp.Answer answer, String location, String what) {
        if (!answer.errors().isEmpty()) {
            throw new SecretsProviderException("Secret '" + name + "': Vault answered HTTP 404 for " + what
                    + " (is the KV mount right?)" + answer.errors());
        }
        boolean deleted = answer.body() != null
                && !answer.body()
                        .path("data")
                        .path("metadata")
                        .path("deletion_time")
                        .asText("")
                        .isEmpty();
        return Lookup.missing(
                "vault has no secret at '" + location + "'" + (deleted ? " (latest version deleted)" : ""));
    }

    private static Lookup read(SecretName name, JsonNode body, String location, String key) {
        JsonNode data = body == null ? null : body.path("data").path("data");
        if (data == null || !data.isObject()) {
            throw new SecretsProviderException("Secret '" + name + "': the Vault answer for '" + location
                    + "' has no data.data object (is the mount a KV version 2 engine?)");
        }
        JsonNode value = data.get(key);
        if (value == null) {
            return Lookup.missing("vault secret '" + location + "' has no key '" + key + "'");
        }
        if (!value.isTextual()) {
            throw new SecretsProviderException("Secret '" + name + "': the key '" + key + "' of the Vault secret '"
                    + location + "' is not a string but " + value.getNodeType());
        }
        if (value.asText().isEmpty()) {
            throw new SecretsProviderException(
                    "Secret '" + name + "': the key '" + key + "' of the Vault secret '" + location + "' is empty");
        }
        return Lookup.found(value.asText());
    }
}
