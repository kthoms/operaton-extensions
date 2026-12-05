/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;

/**
 * One WireMock server for the whole test JVM, standing in for the Entra ID token endpoint and for
 * Microsoft Graph. The engine configuration ({@code operaton.cfg.xml}) learns its port from the
 * system property {@code msgraph.test.port}. Every test starts with {@link #reset()}.
 */
public final class GraphStub {

    public static final String TENANT = "contoso-tenant";
    public static final String CLIENT_ID = "11112222-bbbb-3333-cccc-4444dddd5555";
    public static final String CLIENT_SECRET = "test-secret-not-real";
    public static final String TOKEN = "test-access-token-not-real";
    public static final String TOKEN_PATH = "/" + TENANT + "/oauth2/v2.0/token";

    public static final WireMockServer SERVER =
            new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
        System.setProperty("msgraph.test.port", String.valueOf(SERVER.port()));
        Runtime.getRuntime().addShutdownHook(new Thread(SERVER::stop));
    }

    private GraphStub() {}

    public static String url() {
        return "http://localhost:" + SERVER.port();
    }

    /** Removes every stub and request record, then stubs the token endpoint again. */
    public static void reset() {
        SERVER.resetAll();
        stubToken(TOKEN, 3599);
    }

    /**
     * The token endpoint with the response of the client credentials flow documentation:
     * https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-client-creds-grant-flow#successful-response
     */
    public static void stubToken(String accessToken, int expiresIn) {
        SERVER.stubFor(post(urlEqualTo(TOKEN_PATH))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"token_type\":\"Bearer\",\"expires_in\":" + expiresIn + ",\"access_token\":\""
                                + accessToken + "\"}")));
    }

    /** An application-permission account (client secret) for the stub server. */
    public static GraphAccountConfig app() {
        GraphAccountConfig config = new GraphAccountConfig();
        config.setTenantId(TENANT);
        config.setClientId(CLIENT_ID);
        config.setClientSecret(CLIENT_SECRET);
        config.setAuthority(url());
        config.setBaseUrl(url() + "/v1.0");
        config.setDefaultUser("robot@contoso.com");
        config.setDefaultDriveId("b!defaultDrive");
        config.setRetryDelay(java.time.Duration.ofMillis(5));
        return config;
    }

    /** A delegated account (refresh token) for the stub server. */
    public static GraphAccountConfig delegated() {
        GraphAccountConfig config = app();
        config.setRefreshToken("test-refresh-token-not-real");
        return config;
    }

    /** Factory methods for {@code operaton.cfg.xml}. */
    public static GraphAccountConfig appForEngine() {
        return app();
    }

    public static GraphAccountConfig delegatedForEngine() {
        return delegated();
    }
}
