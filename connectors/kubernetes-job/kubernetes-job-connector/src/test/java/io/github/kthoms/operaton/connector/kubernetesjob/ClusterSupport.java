/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import io.fabric8.kubernetes.api.model.DeletionPropagation;
import io.fabric8.kubernetes.api.model.NamespaceBuilder;
import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.awaitility.Awaitility;
import org.testcontainers.k3s.K3sContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One real k3s cluster (Testcontainers) shared by every test of the module's JVM. It is started on first use and
 * stopped by the Testcontainers resource reaper. A missing Docker fails the tests, it never skips them.
 */
public final class ClusterSupport {

    public static final String K3S_IMAGE = "rancher/k3s:v1.33.5-k3s1";
    /** The namespace the tests run Jobs in. */
    public static final String BATCH = "batch";
    /** A namespace that exists but is not on the allow-list. */
    public static final String FORBIDDEN = "forbidden";
    /** The image of the Jobs: small, with a shell. */
    public static final String IMAGE = "busybox:1.37.0";

    private static final K3sContainer K3S;
    private static final Path KUBECONFIG;
    private static final KubernetesClient CLIENT;

    static {
        // Test cluster only, for small CI and developer disks: the default kubelet taints the node with
        // disk-pressure (every pod stays Pending) when the Docker host has less than 5 % free disk; this cluster only
        // needs a few small images. Never set this eviction threshold on a real cluster.
        K3S = new K3sContainer(DockerImageName.parse(K3S_IMAGE));
        K3S.withCommand(
                "server",
                "--disable=traefik",
                "--disable=metrics-server",
                "--tls-san=" + K3S.getHost(),
                "--kubelet-arg=eviction-hard=imagefs.available<1%,nodefs.available<1%,nodefs.inodesFree<1%");
        K3S.start();
        try {
            KUBECONFIG = Files.createTempFile("k3s-kubeconfig", ".yaml");
            Files.writeString(KUBECONFIG, K3S.getKubeConfigYaml());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write the kubeconfig of the k3s test cluster", e);
        }
        CLIENT = new KubernetesClientBuilder()
                .withConfig(Config.fromKubeconfig(K3S.getKubeConfigYaml()))
                .build();
        for (String namespace : List.of(BATCH, FORBIDDEN)) {
            CLIENT.namespaces()
                    .resource(new NamespaceBuilder()
                            .withNewMetadata()
                            .withName(namespace)
                            .endMetadata()
                            .build())
                    .create();
        }
    }

    private ClusterSupport() {}

    /** An administrator's client of the cluster, for assertions. */
    public static KubernetesClient client() {
        return CLIENT;
    }

    /** The path of the cluster's kubeconfig. */
    public static String kubeconfig() {
        return KUBECONFIG.toString();
    }

    /** A configuration that allows the test namespace and busybox, with short timings. */
    public static KubernetesJobConfig config() {
        KubernetesJobConfig config = new KubernetesJobConfig();
        config.setKubeconfig(kubeconfig());
        config.setAllowedNamespaces(List.of(BATCH));
        config.setAllowedImages(List.of("busybox:.*"));
        config.setAllowedEnvNames(List.of("CUSTOMER_FILE", "GREETING", "DB_PASSWORD"));
        config.setAllowedSecrets(List.of("customer-db"));
        config.setLockDuration(Duration.ofSeconds(6));
        config.setPollInterval(Duration.ofMillis(300));
        config.setResyncPeriod(Duration.ofSeconds(2));
        config.setRetryTimeout(Duration.ofSeconds(1));
        config.setWorkerId("test-worker");
        return config;
    }

    /** The configuration for the engine tests, used by {@code operaton.cfg.xml}. */
    public static KubernetesJobConfig engineConfig() {
        return config();
    }

    /** The Jobs of the connector in the test namespace. */
    public static List<Job> jobs() {
        return CLIENT.batch().v1().jobs().inNamespace(BATCH).list().getItems();
    }

    /** Deletes every Job of the test namespace and waits until they are gone. */
    public static void deleteAllJobs() {
        CLIENT.batch()
                .v1()
                .jobs()
                .inNamespace(BATCH)
                .withPropagationPolicy(DeletionPropagation.FOREGROUND)
                .delete();
        Awaitility.await().atMost(Duration.ofSeconds(60)).until(() -> jobs().isEmpty());
    }
}
