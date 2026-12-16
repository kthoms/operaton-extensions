/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;

/**
 * One WireMock server for the whole test JVM, standing in for the GitLab REST API v4. The engine
 * configuration ({@code operaton.cfg.xml}) learns its port from the system property {@code
 * gitlab.test.port}. Every test starts with {@link #reset()}. The token is a throw-away test value, never
 * a real credential.
 */
public final class GitlabStub {

    public static final String TOKEN = "glpat-test-token-not-real";

    /** The API root of the stubbed instance; every stub path starts with it. */
    public static final String API = "/api/v4";

    /** The default project of {@link #token()} as GitLab addresses it in a URL. */
    public static final String PROJECT = API + "/projects/acme%2Fplatform";

    public static final WireMockServer SERVER =
            new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
        System.setProperty("gitlab.test.port", String.valueOf(SERVER.port()));
        Runtime.getRuntime().addShutdownHook(new Thread(SERVER::stop));
    }

    private GitlabStub() {}

    public static String url() {
        return "http://localhost:" + SERVER.port();
    }

    public static void reset() {
        SERVER.resetAll();
    }

    /** An account with a token and the default project {@code acme/platform}. */
    public static GitlabAccountConfig token() {
        GitlabAccountConfig config = new GitlabAccountConfig();
        config.setBaseUrl(url());
        config.setToken(TOKEN);
        config.setDefaultProject("acme/platform");
        config.setRetryDelay(Duration.ofMillis(5));
        config.setPollInterval(Duration.ofSeconds(1));
        return config;
    }

    /** The account of the engine configuration. */
    public static GitlabAccountConfig tokenForEngine() {
        return token();
    }
}
