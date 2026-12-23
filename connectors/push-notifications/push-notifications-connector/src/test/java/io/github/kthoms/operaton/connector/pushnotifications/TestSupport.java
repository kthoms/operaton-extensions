/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.pushnotifications.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Throwaway keys, provider configurations and fakes for the tests. Nothing here is a real credential. */
public final class TestSupport {

    public static final String PROJECT = "test-project";
    public static final String APNS_TOPIC = "com.example.shop";
    public static final String APNS_TOKEN = "a".repeat(64);
    public static final String APNS_TOKEN_2 = "b".repeat(64);
    public static final String APNS_TOKEN_3 = "c".repeat(64);

    /** Generated for every test run: no key is stored in the repository. */
    public static final KeyPair RSA = generate("RSA", 2048);

    public static final KeyPair EC = generateEc();

    private TestSupport() {}

    private static KeyPair generate(String algorithm, int bits) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(algorithm);
            generator.initialize(bits);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    private static KeyPair generateEc() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    public static String pem(PrivateKey key) {
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
    }

    public static String serviceAccountJson(String tokenUri) {
        Map<String, Object> account = new LinkedHashMap<>();
        account.put("type", "service_account");
        account.put("project_id", PROJECT);
        account.put("private_key_id", "0123456789abcdef");
        account.put("private_key", pem(RSA.getPrivate()));
        account.put("client_email", "push@" + PROJECT + ".iam.gserviceaccount.com");
        if (tokenUri != null) {
            account.put("token_uri", tokenUri);
        }
        return Json.write(account);
    }

    public static PushProviderConfig fcm(String baseUrl) {
        PushProviderConfig config = new PushProviderConfig();
        config.setProvider("fcm");
        config.setServiceAccountJson(serviceAccountJson("https://oauth2.googleapis.com/token"));
        config.setTestBaseUrl(baseUrl);
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxCallDuration(Duration.ofSeconds(120));
        return config;
    }

    public static PushProviderConfig apns(String baseUrl) {
        PushProviderConfig config = new PushProviderConfig();
        config.setProvider("apns");
        config.setPrivateKey(pem(EC.getPrivate()));
        config.setKeyId("ABC123DEFG");
        config.setTeamId("TEAM123456");
        config.setTopic(APNS_TOPIC);
        config.setTestBaseUrl(baseUrl);
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setMaxCallDuration(Duration.ofSeconds(120));
        return config;
    }

    /** A WireMock server on a random port that also speaks cleartext HTTP/2 (APNs needs it). */
    public static WireMockServer wireMock() {
        WireMockServer server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        return server;
    }

    public static String base(WireMockServer server) {
        return "http://localhost:" + server.port();
    }

    /** The claims and header of a JWT whose signature was verified with {@code key}. */
    public static Map<String, Map<String, Object>> verifiedJwt(String jwt, PublicKey key, String alg) {
        String[] parts = jwt.split("\\.");
        if (parts.length != 3) {
            throw new AssertionError("not a JWT: " + parts.length + " parts");
        }
        try {
            Signature signature =
                    Signature.getInstance("ES256".equals(alg) ? "SHA256withECDSAinP1363Format" : "SHA256withRSA");
            signature.initVerify(key);
            signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!signature.verify(Base64.getUrlDecoder().decode(parts[2]))) {
                throw new AssertionError("the JWT signature does not verify");
            }
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
        Map<String, Map<String, Object>> decoded = new LinkedHashMap<>();
        decoded.put(
                "header", Json.readObject(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8)));
        decoded.put(
                "claims", Json.readObject(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8)));
        return decoded;
    }

    /** A clock the test moves. */
    public static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-06-01T10:00:00Z");

        public void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** Records the waits instead of waiting. */
    public static final class RecordingSleeper implements Sleeper {
        private final List<Duration> waits = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void sleep(Duration duration) {
            waits.add(duration);
        }

        public void clear() {
            waits.clear();
        }

        public List<Duration> waits() {
            return new ArrayList<>(waits);
        }
    }
}
