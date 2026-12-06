/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;

/**
 * One WireMock server for the whole test JVM, standing in for the GitHub REST API. The engine
 * configuration ({@code operaton.cfg.xml}) learns its port from the system property {@code
 * github.test.port}. Every test starts with {@link #reset()}. Tokens and keys are throw-away test
 * values, never real credentials.
 */
public final class GithubStub {

    public static final String TOKEN = "ghp_test-token-not-real";
    public static final KeyPair APP_KEY = generateKey();

    public static final WireMockServer SERVER =
            new WireMockServer(wireMockConfig().dynamicPort());

    static {
        SERVER.start();
        System.setProperty("github.test.port", String.valueOf(SERVER.port()));
        Runtime.getRuntime().addShutdownHook(new Thread(SERVER::stop));
    }

    private GithubStub() {}

    public static String url() {
        return "http://localhost:" + SERVER.port();
    }

    public static void reset() {
        SERVER.resetAll();
    }

    /** An account with a token, default owner {@code acme} and repository {@code platform}. */
    public static GithubAccountConfig token() {
        GithubAccountConfig config = new GithubAccountConfig();
        config.setBaseUrl(url());
        config.setToken(TOKEN);
        config.setDefaultOwner("acme");
        config.setDefaultRepo("platform");
        config.setRetryDelay(Duration.ofMillis(5));
        return config;
    }

    /** A GitHub App account with the generated key (PKCS#8 PEM). */
    public static GithubAccountConfig app() {
        GithubAccountConfig config = token();
        config.setToken(null);
        config.setAppId("12345");
        config.setInstallationId("987");
        config.setPrivateKey(pkcs8Pem());
        return config;
    }

    public static GithubAccountConfig tokenForEngine() {
        return token();
    }

    public static GithubAccountConfig appForEngine() {
        return app();
    }

    public static String pkcs8Pem() {
        return pem("PRIVATE KEY", APP_KEY.getPrivate().getEncoded());
    }

    /** The same key as PKCS#1, the format GitHub hands out: the PKCS#8 envelope of a 2048 bit key is 26 bytes. */
    public static String pkcs1Pem() {
        byte[] pkcs8 = APP_KEY.getPrivate().getEncoded();
        return pem("RSA PRIVATE KEY", java.util.Arrays.copyOfRange(pkcs8, 26, pkcs8.length));
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    private static KeyPair generateKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
