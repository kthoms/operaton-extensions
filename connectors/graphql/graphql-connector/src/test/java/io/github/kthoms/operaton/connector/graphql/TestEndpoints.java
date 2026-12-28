/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.graphql;

import java.time.Duration;
import java.util.Map;

/** Builds the endpoints of {@code operaton.cfg.xml} from the ports that {@link AbstractEngineTest} publishes. */
public final class TestEndpoints {

    /** The throwaway bearer token of the WireMock endpoint. */
    public static final String TOKEN = "wiremock-test-token";

    private TestEndpoints() {}

    /** The default endpoint: WireMock, bearer authentication, a fixed tenant header. */
    public static GraphqlEndpointConfig shop() {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl(System.getProperty("graphql.test.wiremock") + "/graphql");
        config.setAuthentication("bearer");
        config.setToken(TOKEN);
        config.setHeaders(Map.of("X-Tenant", "acme"));
        config.setRetryDelay(Duration.ofMillis(10));
        return config;
    }

    /** The same endpoint with a {@code string-variable-limit} of 40. */
    public static GraphqlEndpointConfig small() {
        GraphqlEndpointConfig config = shop();
        config.setStringVariableLimit(40);
        return config;
    }

    /** The real GraphQL server of {@link TestGraphqlServer}. */
    public static GraphqlEndpointConfig real() {
        GraphqlEndpointConfig config = new GraphqlEndpointConfig();
        config.setUrl(System.getProperty("graphql.test.server"));
        config.setAuthentication("bearer");
        config.setToken(TestGraphqlServer.TOKEN);
        return config;
    }
}
