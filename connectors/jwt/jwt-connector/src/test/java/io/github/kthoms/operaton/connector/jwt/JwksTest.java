/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static io.github.kthoms.operaton.connector.jwt.TestKeys.EC_P256;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.ED25519;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.RSA;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.RSA_OTHER;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.config;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.jwt.internal.Ed25519Probe;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Keys from a JWK set served by a local HTTP server (the JDK's {@code HttpServer} on a random
 * loopback port, over {@code http} with {@code allow-insecure-http}): key selection by {@code kid},
 * the cache and its TTL, key rotation and its rate limit, and every way the endpoint can fail.
 */
class JwksTest {

    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    final MutableClock clock = new MutableClock(NOW);
    final AtomicInteger fetches = new AtomicInteger();
    volatile int status = 200;
    volatile String body;
    volatile String location;
    volatile Duration stall = Duration.ZERO;
    volatile long announcedLength = -1;

    HttpServer server;
    JwtKeyRegistry registry;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            fetches.incrementAndGet();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            if (location != null) {
                exchange.getResponseHeaders().add("Location", location);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            long length = announcedLength >= 0 ? announcedLength : bytes.length == 0 ? -1 : bytes.length;
            exchange.sendResponseHeaders(status, length);
            try (OutputStream out = exchange.getResponseBody()) {
                if (!stall.isZero()) {
                    out.write(bytes, 0, Math.min(10, bytes.length));
                    out.flush();
                    try {
                        // a deliberate stall of the test double: the client's deadline must end the call
                        Thread.sleep(stall.toMillis());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return;
                }
                out.write(bytes);
            } catch (IOException e) {
                // the client gave up reading (the size cap or the deadline): expected by those tests
                exchange.close();
            }
        });
        server.start();
        body = new JWKSet(List.of(
                        TestKeys.rsaJwk(RSA, "rsa-1", false),
                        TestKeys.ecJwk(EC_P256, Curve.P_256, "ec-1", false),
                        TestKeys.edJwk(ED25519, "ed-1", false)))
                .toString();
        registry = new JwtKeyRegistry(keys(), null, 2000, clock);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
    }

    Map<String, JwtKeyConfig> keys() {
        Map<String, JwtKeyConfig> keys = new LinkedHashMap<>();
        JwtKeyConfig partner = config("RS256,ES256,EdDSA");
        partner.setJwksUrl(url());
        partner.setAllowInsecureHttp(true);
        partner.setRequestTimeout(Duration.ofSeconds(1));
        keys.put("partner", partner);
        JwtKeyConfig encryptFor = config("RSA-OAEP-256");
        encryptFor.setEncryptionMethods(List.of("A256GCM"));
        encryptFor.setJwksUrl(url());
        encryptFor.setAllowInsecureHttp(true);
        keys.put("partner-enc", encryptFor);
        JwtKeyConfig decryptWith = config("RSA-OAEP-256");
        decryptWith.setEncryptionMethods(List.of("A256GCM"));
        decryptWith.setPem(TestKeys.pem(RSA_OTHER.getPrivate()));
        keys.put("own-enc", decryptWith);
        return keys;
    }

    Map<String, Object> verify(String token) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("key", "partner");
        parameters.put("jwt", token);
        return registry.execute("verify", parameters, true);
    }

    static String token(JWSAlgorithm alg, String kid, JWSSigner signer) throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(alg).keyID(kid).type(JOSEObjectType.JWT).build(),
                new JWTClaimsSet.Builder()
                        .subject("callback-7")
                        .expirationTime(Date.from(NOW.plusSeconds(300)))
                        .build());
        jwt.sign(signer);
        return jwt.serialize();
    }

    static void assertRejected(Runnable call, String reason, String detail) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("JWT_INVALID");
            assertThat(e.getMessage()).startsWith(reason + ": ").contains(detail);
        });
    }

    @Test
    void verifiesWithTheKeyTheKidNamesAndCachesTheSet() throws Exception {
        String rsa = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        String ec = token(JWSAlgorithm.ES256, "ec-1", new ECDSASigner((ECPrivateKey) EC_P256.getPrivate()));
        String ed = token(
                JWSAlgorithm.EdDSA,
                "ed-1",
                Ed25519Probe.signer(TestKeys.edJwk(ED25519, "ed-1", true).toJSONString()));
        assertThat(verify(rsa).get("keyId")).isEqualTo("rsa-1");
        assertThat(verify(ec).get("subject")).isEqualTo("callback-7");
        assertThat(verify(ed).get("algorithm")).isEqualTo("EdDSA");
        assertThat(fetches.get())
                .as("one fetch serves all three within the TTL")
                .isEqualTo(1);

        clock.advance(Duration.ofMinutes(5).minusSeconds(1));
        verify(rsa);
        assertThat(fetches.get()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(1)); // exactly the TTL: fetched again
        verify(rsa);
        assertThat(fetches.get()).isEqualTo(2);
    }

    @Test
    void aTokenWithoutKidIsTriedWithEveryFittingKey() throws Exception {
        String token = token(JWSAlgorithm.ES256, null, new ECDSASigner((ECPrivateKey) EC_P256.getPrivate()));
        assertThat(verify(token).get("verified")).isEqualTo(true);
        String foreign = token(JWSAlgorithm.RS256, null, new RSASSASigner(RSA_OTHER.getPrivate()));
        assertRejected(() -> verify(foreign), "bad-signature", "key 'partner'");
    }

    @Test
    void anUnknownKidFetchesTheSetOnceAgainButNotMoreOftenThanTheMinimumInterval() throws Exception {
        verify(token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate())));
        assertThat(fetches.get()).isEqualTo(1);
        body = new JWKSet(List.of(TestKeys.rsaJwk(RSA, "rsa-1", false), TestKeys.rsaJwk(RSA_OTHER, "rsa-2", false)))
                .toString();
        clock.advance(Duration.ofSeconds(30));
        String rotated = token(JWSAlgorithm.RS256, "rsa-2", new RSASSASigner(RSA_OTHER.getPrivate()));
        assertThat(verify(rotated).get("keyId")).isEqualTo("rsa-2");
        assertThat(fetches.get()).isEqualTo(2);

        String unknown = token(JWSAlgorithm.RS256, "rsa-3", new RSASSASigner(RSA_OTHER.getPrivate()));
        clock.advance(Duration.ofSeconds(29));
        assertRejected(() -> verify(unknown), "unknown-key", "has no key for the token's kid and algorithm");
        assertThat(fetches.get())
                .as("within jwks-refresh-min-interval: no fetch")
                .isEqualTo(2);
        clock.advance(Duration.ofSeconds(1));
        assertRejected(() -> verify(unknown), "unknown-key", "kid");
        assertThat(fetches.get()).isEqualTo(3);
    }

    @Test
    void keysThatDoNotFitAreNamedWhenTheKidMatches() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        KeyPair weak = generator.generateKeyPair();
        JWK encryptionKey = new RSAKey.Builder(TestKeys.rsaJwk(RSA_OTHER, "enc-1", false))
                .keyUse(KeyUse.ENCRYPTION)
                .build();
        body = new JWKSet(List.of(TestKeys.rsaJwk(weak, "weak", false), encryptionKey)).toString();
        String weakToken = token(JWSAlgorithm.RS256, "weak", new RSASSASigner(weak.getPrivate(), true));
        assertRejected(
                () -> verify(weakToken),
                "unknown-key",
                "skipped: key 'weak': RS256 needs an RSA key of at least 2048 bits");
        String encToken = token(JWSAlgorithm.RS256, "enc-1", new RSASSASigner(RSA_OTHER.getPrivate()));
        assertRejected(() -> verify(encToken), "unknown-key", "key 'enc-1' has use 'enc'");
        assertThat(fetches.get())
                .as("a kid that is present is no reason to fetch again")
                .isEqualTo(1);
    }

    @Test
    void anHmacTokenIsNeverCheckedAgainstAJwkSet() throws Exception {
        String token =
                token(JWSAlgorithm.HS256, "rsa-1", new MACSigner(RSA.getPublic().getEncoded()));
        assertRejected(() -> verify(token), "algorithm-not-allowed", "[RS256, ES256, EdDSA]");
        assertThat(fetches.get())
                .as("the algorithm is refused before any key is fetched")
                .isZero();
    }

    @Test
    void privateMembersOfAPublishedSetAreIgnoredAndASetNeverSigns() throws Exception {
        body = new JWKSet(TestKeys.rsaJwk(RSA, "rsa-1", true)).toString();
        assertThat(verify(token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate())))
                        .get("verified"))
                .isEqualTo(true);
        assertThatThrownBy(() -> registry.execute("sign", Map.of("key", "partner", "claims", Map.of()), true))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("key 'partner' is a JWK set (jwks-url) of public keys and cannot sign");
    }

    @Test
    void encryptsForTheEncryptionKeyOfTheSet() {
        JWK encryptionKey = new RSAKey.Builder(TestKeys.rsaJwk(RSA_OTHER, "enc-1", false))
                .keyUse(KeyUse.ENCRYPTION)
                .build();
        JWK signingKey = new RSAKey.Builder(TestKeys.rsaJwk(RSA, "rsa-1", false))
                .keyUse(KeyUse.SIGNATURE)
                .build();
        body = new JWKSet(List.of(signingKey, encryptionKey)).toString();
        Map<String, Object> encrypted =
                registry.execute("encrypt", Map.of("key", "partner-enc", "claims", Map.of("sub", "s")), true);
        assertThat(encrypted.get("keyId")).isEqualTo("enc-1");
        Map<String, Object> decrypted =
                registry.execute("decrypt", Map.of("key", "own-enc", "jwt", encrypted.get("token")), true);
        assertThat(decrypted.get("subject")).isEqualTo("s");

        body = new JWKSet(List.of(encryptionKey, TestKeys.rsaJwk(RSA, "rsa-1", false))).toString();
        clock.advance(Duration.ofMinutes(5));
        assertThatThrownBy(() -> registry.execute("encrypt", Map.of("key", "partner-enc", "claims", Map.of()), true))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("has 2 keys for RSA-OAEP-256, exactly one is needed; set key-id to choose one");
    }

    @Test
    void endpointFailuresFailTheCallLoudly() throws Exception {
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        status = 404;
        assertThatThrownBy(() -> verify(token))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessage("JWKS of key 'partner' answered HTTP 404, expected 200");
        status = 302;
        location = "https://elsewhere.example/jwks";
        assertThatThrownBy(() -> verify(token))
                .hasMessageContaining("answered HTTP 302")
                .as("redirects are not followed");
        location = null;
        status = 200;
        body = "<html>not json</html>";
        assertThatThrownBy(() -> verify(token))
                .hasMessage("JWKS of key 'partner' is not a JWK set (RFC 7517 section 5)");
        body = "{\"keys\":[]}";
        assertThatThrownBy(() -> verify(token)).hasMessage("JWKS of key 'partner' has no keys");
        List<JWK> many = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            many.add(TestKeys.octJwk(TestKeys.SECRET, "k" + i));
        }
        body = new JWKSet(many).toString(false);
        assertThatThrownBy(() -> verify(token)).hasMessage("JWKS of key 'partner' has 101 keys, more than 100");
        assertThat(fetches.get()).isEqualTo(5);
    }

    @Test
    void answersOverTheSizeCapAreRefused() throws Exception {
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        String set = new JWKSet(TestKeys.rsaJwk(RSA, "rsa-1", false)).toString();
        body = set.substring(0, set.length() - 3) + ",\"pad\":\"" + "x".repeat(262_144) + "\"}]}";
        assertThatThrownBy(() -> verify(token)).hasMessage("JWKS of key 'partner' is larger than 262144 bytes");
        // one byte below the cap is read and parsed
        String padded = set.substring(0, set.length() - 3) + ",\"pad\":\"\"}]}";
        body = set.substring(0, set.length() - 3) + ",\"pad\":\"" + "x".repeat(262_144 - padded.length()) + "\"}]}";
        assertThat(body.getBytes(StandardCharsets.UTF_8)).hasSize(262_144);
        assertThat(verify(token).get("verified")).isEqualTo(true);
    }

    @Test
    void aStalledAnswerEndsAtTheRequestTimeout() throws Exception {
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        stall = Duration.ofSeconds(5);
        long started = System.nanoTime();
        assertThatThrownBy(() -> verify(token))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessage("JWKS of key 'partner' was not answered completely within request-timeout PT1S");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
    }
}
