/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

/**
 * The validated Vault settings. {@link #toString()} hides the token.
 *
 * @param address the Vault address ({@code https://vault.example.org:8200/}), ending with a slash
 * @param kvMount the mount path of the KV version 2 secrets engine, without slashes at either end
 * @param authMethod how the plugin authenticates
 * @param token the Vault token for {@link AuthMethod#TOKEN} given as text or environment variable, otherwise
 *     {@code null}
 * @param tokenFile the token file for {@link AuthMethod#TOKEN} given as {@code file:PATH}, otherwise {@code null}
 * @param kubernetesRole the Vault role for {@link AuthMethod#KUBERNETES}, otherwise {@code null}
 * @param kubernetesAuthMount the mount path of the Kubernetes auth method
 * @param kubernetesJwtPath the service account token file
 * @param requestTimeout the deadline of one HTTP request, answer included
 */
public record VaultConfig(
        URI address,
        String kvMount,
        AuthMethod authMethod,
        String token,
        Path tokenFile,
        String kubernetesRole,
        String kubernetesAuthMount,
        Path kubernetesJwtPath,
        Duration requestTimeout) {

    /** The supported Vault auth methods. */
    public enum AuthMethod {
        /** A fixed Vault token. */
        TOKEN,
        /** Login with the pod's service account token at the Kubernetes auth method. */
        KUBERNETES
    }

    @Override
    public String toString() {
        return "VaultConfig[address=" + address + ", kvMount=" + kvMount + ", authMethod=" + authMethod
                + ", token=" + (token == null ? "none" : "***") + ", tokenFile=" + tokenFile + ", kubernetesRole="
                + kubernetesRole
                + ", kubernetesAuthMount=" + kubernetesAuthMount + ", kubernetesJwtPath=" + kubernetesJwtPath
                + ", requestTimeout=" + requestTimeout + "]";
    }
}
