/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.ConfigBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.nio.file.Files;
import java.nio.file.Path;

/** Builds the Kubernetes client of the settings. Stateless. Not API. */
public final class ClusterClients {

    private ClusterClients() {}

    /**
     * The client for the settings: the kubeconfig file when {@code kubeconfig} is set, otherwise the client's own
     * auto-configuration (the in-cluster service account when running in a pod, else {@code KUBECONFIG} or {@code
     * ~/.kube/config}). The request and connect timeouts of the settings apply to every call.
     *
     * @throws KubernetesJobConnectorException when the kubeconfig cannot be read
     */
    public static KubernetesClient create(KubernetesJobSettings settings) {
        Config base;
        if (settings.kubeconfig() != null) {
            Path file = Path.of(settings.kubeconfig());
            if (!Files.isReadable(file)) {
                throw new KubernetesJobConnectorException(KubernetesJobSettings.PREFIX + "kubeconfig '"
                        + settings.kubeconfig() + "' does not exist or is not readable");
            }
            try {
                base = Config.fromKubeconfig(settings.context(), file.toFile());
            } catch (RuntimeException e) {
                throw new KubernetesJobConnectorException(
                        KubernetesJobSettings.PREFIX + "kubeconfig '" + settings.kubeconfig()
                                + "' cannot be read as a kubeconfig file: " + e.getMessage(),
                        e);
            }
        } else {
            base = Config.autoConfigure(settings.context());
        }
        Config config = new ConfigBuilder(base)
                .withRequestTimeout((int) settings.requestTimeout().toMillis())
                .withConnectionTimeout((int) settings.connectTimeout().toMillis())
                .build();
        return new KubernetesClientBuilder().withConfig(config).build();
    }
}
