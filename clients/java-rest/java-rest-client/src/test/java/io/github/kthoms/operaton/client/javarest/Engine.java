/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.time.Duration;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * The real engine of the integration tests, shared by all of them in this JVM: {@code operaton/operaton:<version>} started with
 * Testcontainers, the version passed as the system property {@code operaton.version}
 * ({@code -Doperaton.version=<x.y.z>}, from the Maven command line). With the environment variables {@code OPERATON_URL} (the
 * base URL of the REST API, for example {@code http://127.0.0.1:18101/engine-rest}) and {@code OPERATON_VERSION} the tests use that
 * engine instead and start nothing.
 */
final class Engine {

    /** The Operaton version under test, for example {@code 2.2.3}. */
    static final String VERSION;

    /** The base URL of the REST API, for example {@code http://localhost:32768/engine-rest}. */
    static final String BASE_URL;

    private static final GenericContainer<?> CONTAINER;

    static {
        String externalUrl = System.getenv("OPERATON_URL");
        if (externalUrl != null && !externalUrl.isBlank()) {
            String version = System.getenv("OPERATON_VERSION");
            if (version == null || version.isBlank()) {
                throw new IllegalStateException(
                        "OPERATON_URL is set, so OPERATON_VERSION (the version of that engine) is required");
            }
            VERSION = version;
            BASE_URL = externalUrl;
            CONTAINER = null;
        } else {
            String version = System.getProperty("operaton.version");
            if (version == null || version.isBlank()) {
                throw new IllegalStateException(
                        "the system property operaton.version is not set: run with -Doperaton.version=<x.y.z>");
            }
            VERSION = version;
            CONTAINER = new GenericContainer<>(DockerImageName.parse("operaton/operaton:" + version))
                    .withExposedPorts(8080)
                    // no disk: the engine's database, logs and temporary files live in memory and go with the container
                    .withTmpFs(java.util.Map.of(
                            "/tmp", "rw,mode=1777",
                            "/operaton/operaton-h2-default", "rw,uid=1000,gid=1000,mode=0755",
                            "/operaton/logs", "rw,uid=1000,gid=1000,mode=0755"))
                    .waitingFor(Wait.forHttp("/engine-rest/version")
                            .forStatusCode(200)
                            .withStartupTimeout(Duration.ofMinutes(4)));
            CONTAINER.start();
            BASE_URL = "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(8080) + "/engine-rest";
            Runtime.getRuntime().addShutdownHook(new Thread(CONTAINER::stop, "stop-operaton-" + version));
        }
    }

    private Engine() {}

    /**
     * The image's invoice demo moves the engine's clock back by days while it starts, after {@code /engine-rest} already answers.
     * A test that compares engine times must not run before that has happened: wait once until the engine has historic
     * {@code invoice} instances and their number has not changed for {@link #SETTLE}, bounded by {@link #SETTLE_LIMIT}.
     */
    private static final Duration SETTLE = Duration.ofSeconds(3);

    private static final Duration SETTLE_LIMIT = Duration.ofMinutes(2);

    static {
        awaitTheDemoData();
    }

    private static void awaitTheDemoData() {
        long deadline = System.nanoTime() + SETTLE_LIMIT.toNanos();
        io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi history =
                new io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi(apiClient());
        int last = -1;
        long stableSince = System.nanoTime();
        while (System.nanoTime() < deadline) {
            int count;
            try {
                count = history.getHistoricProcessInstances(io.github.kthoms.operaton.client.javarest.api
                                .HistoricProcessInstanceApi.APIGetHistoricProcessInstancesRequest.newBuilder()
                                .processDefinitionKey("invoice")
                                .build())
                        .size();
            } catch (ApiException e) {
                throw new IllegalStateException("cannot count the historic invoice instances of " + BASE_URL, e);
            }
            if (count != last) {
                last = count;
                stableSince = System.nanoTime();
            } else if (count > 0 && System.nanoTime() - stableSince >= SETTLE.toNanos()) {
                return;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for the invoice demo data", e);
            }
        }
        throw new IllegalStateException("the engine " + VERSION + " at " + BASE_URL + " has " + Math.max(last, 0)
                + " historic invoice instances that did not settle (more than 0, unchanged for " + SETTLE + ") within "
                + SETTLE_LIMIT + ": the image's demo data is not loaded, and engine times cannot be trusted");
    }

    static ApiClient apiClient() {
        return OperatonClientConfig.builder()
                .baseUrl(BASE_URL)
                // a Docker host that is not this machine (a remote Docker) is plain http by nature of the test setup
                .allowInsecureHttp(!isLoopback(java.net.URI.create(BASE_URL).getHost()))
                .readTimeout(Duration.ofSeconds(60))
                .build()
                .apiClient();
    }

    private static boolean isLoopback(String host) {
        return host.equals("localhost")
                || host.endsWith(".localhost")
                || host.startsWith("127.")
                || host.equals("[::1]");
    }
}
