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
                    .waitingFor(Wait.forHttp("/engine-rest/version")
                            .forStatusCode(200)
                            .withStartupTimeout(Duration.ofMinutes(4)));
            CONTAINER.start();
            BASE_URL = "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(8080) + "/engine-rest";
            Runtime.getRuntime().addShutdownHook(new Thread(CONTAINER::stop, "stop-operaton-" + version));
        }
    }

    private Engine() {}

    static ApiClient apiClient() {
        return OperatonClientConfig.builder()
                .baseUrl(BASE_URL)
                .readTimeout(Duration.ofSeconds(60))
                .build()
                .apiClient();
    }
}
