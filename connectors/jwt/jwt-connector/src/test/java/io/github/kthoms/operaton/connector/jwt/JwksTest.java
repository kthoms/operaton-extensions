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
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.jwt.internal.Ed25519Probe;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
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
    /** A failed fetch is answered from memory for min(jwks-refresh-min-interval, 5 s). */
    static final Duration FAILURE_CACHE = Duration.ofSeconds(5);

    final MutableClock clock = new MutableClock(NOW);
    final AtomicInteger fetches = new AtomicInteger();
    volatile int status = 200;
    volatile String body;
    volatile String location;
    volatile Duration stall = Duration.ZERO;
    volatile long announcedLength = -1;
    volatile boolean chunked;
    volatile Duration delay = Duration.ZERO;

    HttpServer server;
    JwtKeyRegistry registry;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            fetches.incrementAndGet();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            if (!delay.isZero()) {
                try {
                    // a deliberate delay of the test double: concurrent callers must share one fetch
                    Thread.sleep(delay.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (location != null) {
                exchange.getResponseHeaders().add("Location", location);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            long length = chunked ? 0 : announcedLength >= 0 ? announcedLength : bytes.length == 0 ? -1 : bytes.length;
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
        // the test tokens carry neither iss nor aud
        partner.setAllowAnyIssuer(true);
        partner.setAllowAnyAudience(true);
        partner.setRequestTimeout(Duration.ofSeconds(1));
        keys.put("partner", partner);
        JwtKeyConfig encryptFor = config("RSA-OAEP-256");
        encryptFor.setEncryptionMethods(List.of("A256GCM"));
        encryptFor.setJwksUrl(url());
        encryptFor.setAllowInsecureHttp(true);
        keys.put("partner-enc", encryptFor);
        JwtKeyConfig encryptForEc = config("ECDH-ES");
        encryptForEc.setEncryptionMethods(List.of("A256GCM"));
        encryptForEc.setJwksUrl(url());
        encryptForEc.setAllowInsecureHttp(true);
        keys.put("partner-ec-enc", encryptForEc);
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
    void keysThatDoNotFitAreNotNamedInTheErrorWhenTheKidMatches() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        KeyPair weak = generator.generateKeyPair();
        JWK encryptionKey = new RSAKey.Builder(TestKeys.rsaJwk(RSA_OTHER, "enc-1", false))
                .keyUse(KeyUse.ENCRYPTION)
                .build();
        body = new JWKSet(List.of(TestKeys.rsaJwk(weak, "weak", false), encryptionKey)).toString();
        String weakToken = token(JWSAlgorithm.RS256, "weak", new RSASSASigner(weak.getPrivate(), true));
        // the kid and the reasons for skipping a key come from the remote set: they are not in the error text
        assertThatThrownBy(() -> verify(weakToken)).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("JWT_INVALID");
            assertThat(e.getMessage())
                    .isEqualTo("unknown-key: the JWK set of key 'partner' has no key for the token's kid and algorithm")
                    .doesNotContain("weak")
                    .doesNotContain("2048");
        });
        String encToken = token(JWSAlgorithm.RS256, "enc-1", new RSASSASigner(RSA_OTHER.getPrivate()));
        assertThatThrownBy(() -> verify(encToken))
                .isInstanceOfSatisfying(
                        BpmnError.class,
                        e -> assertThat(e.getMessage()).doesNotContain("enc-1").doesNotContain("use '"));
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
                .hasMessageContaining("has 2 keys for RSA-OAEP-256, exactly one is needed; set key-id to choose one")
                .hasMessageNotContaining("skipped");
    }

    /** The generator point of secp256k1: a valid public key on a curve the connector does not support. */
    static String secp256k1Entry(String use, String kid) {
        String x = Base64URL.encode(
                        new BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16)
                                .toByteArray())
                .toString();
        String y = Base64URL.encode(
                        new BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16)
                                .toByteArray())
                .toString();
        return "{\"kty\":\"EC\",\"crv\":\"secp256k1\",\"use\":\"" + use + "\",\"kid\":\"" + kid + "\",\"x\":\"" + x
                + "\",\"y\":\"" + y + "\"}";
    }

    @Test
    void keysThePartnerPublishesAndTheConnectorCannotUseDoNotStopTheOnesItCan() throws Exception {
        String unknownKty = "{\"kty\":\"foo\",\"kid\":\"odd\"}";
        String unknownOkpCurve = "{\"kty\":\"OKP\",\"crv\":\"Foo25519\",\"kid\":\"okp\",\"x\":\"AAAA\"}";
        String offCurve = "{\"kty\":\"EC\",\"crv\":\"P-256\",\"kid\":\"bad\",\"x\":\"AQ\",\"y\":\"AQ\"}";
        String good = TestKeys.rsaJwk(RSA, "rsa-1", false).toJSONString();
        body = "{\"keys\":["
                + String.join(",", secp256k1Entry("sig", "k1"), unknownKty, unknownOkpCurve, offCurve, good) + "]}";
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        assertThat(verify(token).get("verified")).isEqualTo(true);
        // a kid-less token is tried with every fitting key: the unusable ones are skipped
        String kidless = token(JWSAlgorithm.RS256, null, new RSASSASigner(RSA.getPrivate()));
        assertThat(verify(kidless).get("verified")).isEqualTo(true);
        // a token whose kid names the unusable key is an unknown key, not a failure of the whole set
        String k1Token = token(JWSAlgorithm.ES256, "k1", new ECDSASigner((ECPrivateKey) EC_P256.getPrivate()));
        assertRejected(() -> verify(k1Token), "unknown-key", "has no key for the token's kid and algorithm");
    }

    @Test
    void aSetOfWhichNoEntryCanBeReadFailsLoudly() throws Exception {
        body = "{\"keys\":[{\"kty\":\"foo\",\"kid\":\"odd\"},{\"kty\":\"OKP\",\"crv\":\"Foo25519\",\"x\":\"AAAA\"}]}";
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        assertThatThrownBy(() -> verify(token))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessage("JWKS of key 'partner' has 2 entries, none of which can be read");
        clock.advance(FAILURE_CACHE);
        body = "{\"keys\":\"nope\"}";
        assertThatThrownBy(() -> verify(token))
                .hasMessage("JWKS of key 'partner' is not a JWK set (RFC 7517 section 5)");
    }

    @Test
    void encryptingForAnEcSetSkipsAKeyOnACurveEcdhEsCannotUse() throws Exception {
        ECKey p256 = new ECKey.Builder(TestKeys.ecJwk(EC_P256, Curve.P_256, "ec-enc", false))
                .keyUse(KeyUse.ENCRYPTION)
                .build();
        // next to a usable key the unsupported-curve key is skipped: exactly one key is left
        body = "{\"keys\":[" + secp256k1Entry("enc", "k1") + "," + p256.toJSONString() + "]}";
        Map<String, Object> encrypted =
                registry.execute("encrypt", Map.of("key", "partner-ec-enc", "claims", Map.of("sub", "s")), true);
        assertThat(encrypted.get("keyId")).isEqualTo("ec-enc");
        // alone it is no key at all: a clear error, not a failure inside the encrypter
        clock.advance(Duration.ofMinutes(5));
        body = "{\"keys\":[" + secp256k1Entry("enc", "k1") + "]}";
        assertThatThrownBy(() -> registry.execute("encrypt", Map.of("key", "partner-ec-enc", "claims", Map.of()), true))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("has 0 keys for ECDH-ES, exactly one is needed");
    }

    @Test
    void endpointFailuresFailTheCallLoudly() throws Exception {
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        status = 404;
        assertThatThrownBy(() -> verify(token))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessage("JWKS of key 'partner' answered HTTP 404, expected 200");
        clock.advance(FAILURE_CACHE);
        status = 302;
        location = "https://elsewhere.example/jwks";
        assertThatThrownBy(() -> verify(token))
                .hasMessageContaining("answered HTTP 302")
                .as("redirects are not followed");
        clock.advance(FAILURE_CACHE);
        location = null;
        status = 200;
        body = "<html>not json</html>";
        assertThatThrownBy(() -> verify(token))
                .hasMessage("JWKS of key 'partner' is not a JWK set (RFC 7517 section 5)");
        clock.advance(FAILURE_CACHE);
        body = "{\"keys\":[]}";
        assertThatThrownBy(() -> verify(token)).hasMessage("JWKS of key 'partner' has no keys");
        List<JWK> many = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            many.add(TestKeys.octJwk(TestKeys.SECRET, "k" + i));
        }
        clock.advance(FAILURE_CACHE);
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
        clock.advance(FAILURE_CACHE);
        // one byte below the cap is read and parsed
        String padded = set.substring(0, set.length() - 3) + ",\"pad\":\"\"}]}";
        body = set.substring(0, set.length() - 3) + ",\"pad\":\"" + "x".repeat(262_144 - padded.length()) + "\"}]}";
        assertThat(body.getBytes(StandardCharsets.UTF_8)).hasSize(262_144);
        assertThat(verify(token).get("verified")).isEqualTo(true);
    }

    @Test
    void aChunkedAnswerOverTheCapWithoutContentLengthIsRefusedAndTheKeyLimitIsInclusive() throws Exception {
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        String set = new JWKSet(TestKeys.rsaJwk(RSA, "rsa-1", false)).toString();
        chunked = true;
        body = set.substring(0, set.length() - 3) + ",\"pad\":\"" + "x".repeat(262_144) + "\"}]}";
        assertThatThrownBy(() -> verify(token)).hasMessage("JWKS of key 'partner' is larger than 262144 bytes");
        clock.advance(FAILURE_CACHE);
        // exactly 100 keys are accepted (101 is refused above); the unsupported ones are skipped
        List<JWK> hundred = new ArrayList<>();
        hundred.add(TestKeys.rsaJwk(RSA, "rsa-1", false));
        for (int i = 1; i < 100; i++) {
            hundred.add(TestKeys.octJwk(TestKeys.SECRET, "k" + i));
        }
        body = new JWKSet(hundred).toString(false);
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

    @Test
    void forgedKidsDuringAnOutageDoNotFetchOncePerToken() throws Exception {
        status = 503;
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tokens.add(token(JWSAlgorithm.RS256, "forged-" + i, new RSASSASigner(RSA_OTHER.getPrivate())));
        }
        for (String token : tokens) {
            assertThatThrownBy(() -> verify(token))
                    .isInstanceOf(JwtConnectorException.class)
                    .hasMessageContaining("answered HTTP 503");
        }
        assertThat(fetches.get())
                .as("the failure is cached: ten tokens, one fetch")
                .isEqualTo(1);
        clock.advance(Duration.ofSeconds(5).minusMillis(1));
        assertThatThrownBy(() -> verify(tokens.get(0))).hasMessageContaining("answered HTTP 503");
        assertThat(fetches.get()).isEqualTo(1);
        clock.advance(Duration.ofMillis(1));
        assertThatThrownBy(() -> verify(tokens.get(0))).hasMessageContaining("answered HTTP 503");
        assertThat(fetches.get()).as("the cached failure expires after 5 s").isEqualTo(2);

        status = 200;
        clock.advance(Duration.ofSeconds(5));
        assertThat(verify(token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate())))
                        .get("verified"))
                .as("the endpoint is back: the next call fetches")
                .isEqualTo(true);
        assertThat(fetches.get()).isEqualTo(3);
    }

    @Test
    void anOutageAfterASuccessfulFetchIsRateLimitedOnTheLastAttempt() throws Exception {
        verify(token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate())));
        assertThat(fetches.get()).isEqualTo(1);
        status = 503;
        clock.advance(Duration.ofSeconds(30));
        String forged = token(JWSAlgorithm.RS256, "forged", new RSASSASigner(RSA_OTHER.getPrivate()));
        assertThatThrownBy(() -> verify(forged))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("answered HTTP 503");
        assertThat(fetches.get()).as("one attempt after the interval").isEqualTo(2);
        for (int i = 0; i < 10; i++) {
            assertRejected(() -> verify(forged), "unknown-key", "has no key for the token's kid and algorithm");
        }
        assertThat(fetches.get())
                .as("the failed attempt counts: no further fetch within the interval")
                .isEqualTo(2);
        clock.advance(Duration.ofSeconds(30));
        assertThatThrownBy(() -> verify(forged)).hasMessageContaining("answered HTTP 503");
        assertThat(fetches.get()).isEqualTo(3);
    }

    @Test
    void concurrentCallersShareOneFetch() throws Exception {
        delay = Duration.ofMillis(400);
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        int callers = 8;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(callers);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        try {
            List<java.util.concurrent.Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    return verify(token).get("verified");
                }));
            }
            go.countDown();
            for (java.util.concurrent.Future<Object> result : results) {
                assertThat(result.get(10, java.util.concurrent.TimeUnit.SECONDS))
                        .isEqualTo(true);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(fetches.get()).as("single flight").isEqualTo(1);
    }

    @Test
    void callersWaitingForAStalledFetchAreBoundedByTheRequestTimeout() throws Exception {
        stall = Duration.ofSeconds(8);
        String token = token(JWSAlgorithm.RS256, "rsa-1", new RSASSASigner(RSA.getPrivate()));
        int callers = 6;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(callers);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        long started = System.nanoTime();
        try {
            List<java.util.concurrent.Future<Throwable>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        verify(token);
                        return null;
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            go.countDown();
            for (java.util.concurrent.Future<Throwable> result : results) {
                assertThat(result.get(6, java.util.concurrent.TimeUnit.SECONDS))
                        .isInstanceOf(JwtConnectorException.class)
                        .hasMessageContaining("request-timeout PT1S");
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(fetches.get()).as("one fetch, however many callers waited").isEqualTo(1);
    }
}
