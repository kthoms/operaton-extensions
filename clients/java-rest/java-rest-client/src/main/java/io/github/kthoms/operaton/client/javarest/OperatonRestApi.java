/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import java.time.Duration;
import java.util.List;

/**
 * What this client is generated from and verified with. A unit test compares {@link #REST_API_VERSION} with the version of the
 * OpenAPI document the build pins ({@code operaton-rest-api.version} in {@code pom.xml}) and
 * {@link #COMPATIBLE_OPERATON_MINORS} with {@code compatibility} in {@code extension.yml}.
 */
public final class OperatonRestApi {

    /** Version of the Operaton REST API document (org.operaton.bpm:operaton-engine-rest-openapi) the client is generated from. */
    public static final String REST_API_VERSION = "2.2.3";

    /**
     * The Operaton minors the client's integration tests run against, each against a real engine at the latest patch of the minor
     * that the compatibility matrix pins. The client is not claimed to work with any other minor.
     */
    public static final List<String> COMPATIBLE_OPERATON_MINORS = List.of("1.0", "1.1", "2.0", "2.1", "2.2");

    /** Time {@code ApiClient} waits for a connection when it is created without a configuration: 10 seconds. */
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    /**
     * Bound of one whole exchange (sending the request and reading the complete answer, body included) when the {@code ApiClient} is
     * created without a configuration: 60 seconds.
     */
    public static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(60);

    private OperatonRestApi() {
        throw new AssertionError("constants only");
    }
}
