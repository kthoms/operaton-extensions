/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Shared fixtures: an RSA key pair, a config that points at WireMock, the OAuth stubs, signed Connect payloads. */
final class TestSupport {

    static final String ACCOUNT = "11111111-2222-3333-4444-555555555555";
    static final String TEMPLATE = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    static final String ENVELOPE = "99999999-8888-7777-6666-555555555555";
    static final String HMAC_KEY = "connect-key-one";
    static final KeyPair KEYS = generate();

    private TestSupport() {}

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String pkcs8Pem() {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(KEYS.getPrivate().getEncoded());
        return "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----\n";
    }

    /**
     * A started WireMock server on a free port, bound to the IPv4 loopback address only. A server bound to the wildcard
     * address can be handed a port on which another process on the machine (a container's forwarded port, another
     * build's server) already listens on 127.0.0.1 or ::1: the OS allows both, a connection to localhost then reaches
     * the other listener and the test sees its 404. Bound to 127.0.0.1 itself, a taken port fails the start loudly, and
     * the next free port is tried.
     */
    static WireMockServer startServer() {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            WireMockServer server = new WireMockServer(
                    WireMockConfiguration.options().dynamicPort().bindAddress("127.0.0.1"));
            try {
                server.start();
                return server;
            } catch (RuntimeException e) {
                last = e;
            }
        }
        throw new IllegalStateException("could not start a WireMock server on 127.0.0.1 in 5 attempts", last);
    }

    /** A valid configuration whose OAuth host and base URI are the WireMock server. */
    static DocusignConfig config(WireMockServer server) {
        DocusignConfig config = new DocusignConfig();
        config.setAccountId(ACCOUNT);
        config.setIntegrationKey("integration-key");
        config.setUserId("user-guid");
        config.setPrivateKey(pkcs8Pem());
        config.setAuthHost("localhost:" + server.port());
        config.setAllowedHosts(List.of("localhost"));
        config.setAllowInsecureHttp(true);
        config.setConnectTimeout(Duration.ofSeconds(2));
        config.setRequestTimeout(Duration.ofSeconds(2));
        config.setMaxCallDuration(Duration.ofSeconds(10));
        config.setConnectHmacKeys(List.of(HMAC_KEY));
        return config;
    }

    static void stubOAuth(WireMockServer server, int expiresIn) {
        server.stubFor(post(urlPathEqualTo("/oauth/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\",\"expires_in\":" + expiresIn
                                + "}")));
        server.stubFor(get(urlPathEqualTo("/oauth/userinfo"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody(
                                "{\"accounts\":[{\"account_id\":\"" + ACCOUNT.toUpperCase() + "\",\"is_default\":true,"
                                        + "\"base_uri\":\"http://localhost:" + server.port() + "\"}]}")));
    }

    static String api(String path) {
        return "/restapi/v2.1/accounts/" + ACCOUNT + path;
    }

    static String event(String name, String envelopeId, String generated) {
        return "{\"event\":\"" + name + "\",\"apiVersion\":\"v2.1\",\"uri\":\"/restapi/v2.1/accounts/" + ACCOUNT
                + "/envelopes/" + envelopeId + "\",\"retryCount\":0,\"configurationId\":1,\"generatedDateTime\":\""
                + generated + "\",\"data\":{\"accountId\":\"" + ACCOUNT + "\",\"userId\":\"u\",\"envelopeId\":\""
                + envelopeId + "\"}}";
    }

    static String sign(String key, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static String uuid() {
        return UUID.randomUUID().toString();
    }
}
