/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static io.github.kthoms.operaton.connector.jwt.TestKeys.EC_P256;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.EC_P384;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.ED25519;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.RSA;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.RSA_OTHER;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.config;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.pem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.CompressionAlgorithm;
import com.nimbusds.jose.EncryptionMethod;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWEAlgorithm;
import com.nimbusds.jose.JWEHeader;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSAEncrypter;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jwt.EncryptedJWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import io.github.kthoms.operaton.connector.jwt.internal.Ed25519Probe;
import java.nio.charset.StandardCharsets;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The five operations on a registry with a clock the test controls: sign and verify with every
 * algorithm family, the token checks with their boundaries, the refusal of {@code alg=none} and of
 * algorithm confusion, encryption and decryption, decoding, and the parameter checks.
 */
class OperationsTest {

    static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    final MutableClock clock = new MutableClock(NOW);
    final JwtKeyRegistry registry = new JwtKeyRegistry(keys(), "rsa", 2000, clock);

    static Map<String, JwtKeyConfig> keys() {
        Map<String, JwtKeyConfig> keys = new LinkedHashMap<>();
        JwtKeyConfig rsa = config("RS256,PS256");
        rsa.setPem(pem(RSA.getPrivate()));
        rsa.setKeyId("rsa-1");
        rsa.setIssuer("https://issuer.example");
        rsa.setAudience(List.of("partner", "backup"));
        keys.put("rsa", rsa);
        JwtKeyConfig rsaPublic = config("RS256");
        rsaPublic.setPem(pem(RSA.getPublic()));
        keys.put("rsa-public", rsaPublic);
        JwtKeyConfig ec = config("ES256");
        ec.setPem(pem(EC_P256));
        keys.put("ec", ec);
        JwtKeyConfig ecPrivateOnly = config("ES256");
        ecPrivateOnly.setPem(pem(EC_P256.getPrivate()));
        keys.put("ec-private", ecPrivateOnly);
        JwtKeyConfig ec384 = config("ES384");
        ec384.setJwk(TestKeys.ecJwk(EC_P384, Curve.P_384, "ec384", true).toJSONString());
        keys.put("ec384", ec384);
        JwtKeyConfig ed = config("EdDSA,Ed25519");
        ed.setJwk(TestKeys.edJwk(ED25519, "ed-1", true).toJSONString());
        keys.put("ed", ed);
        JwtKeyConfig edPem = config("EdDSA");
        edPem.setPem(pem(ED25519));
        keys.put("ed-pem", edPem);
        JwtKeyConfig hmac = config("HS256");
        hmac.setSecret(TestKeys.SECRET);
        hmac.setRequireExpiration(false);
        keys.put("hmac", hmac);
        JwtKeyConfig typed = config("HS256");
        typed.setSecret(TestKeys.SECRET);
        typed.setAllowedTypes(List.of("at+jwt"));
        keys.put("typed", typed);
        JwtKeyConfig enc = config("RSA-OAEP-256,RSA-OAEP");
        enc.setEncryptionMethods(List.of("A256GCM", "A128CBC-HS256"));
        enc.setJwk(TestKeys.rsaJwk(RSA_OTHER, "enc-1", true).toJSONString());
        keys.put("enc", enc);
        JwtKeyConfig encPublic = config("RSA-OAEP-256");
        encPublic.setEncryptionMethods(List.of("A256GCM"));
        encPublic.setJwk(TestKeys.rsaJwk(RSA_OTHER, "enc-1", false).toJSONString());
        keys.put("enc-public", encPublic);
        JwtKeyConfig ecdh = config("ECDH-ES+A128KW");
        ecdh.setEncryptionMethods(List.of("A128GCM"));
        ecdh.setPem(pem(EC_P256));
        keys.put("ecdh", ecdh);
        JwtKeyConfig dir = config("dir");
        dir.setEncryptionMethods(List.of("A256GCM"));
        dir.setSecret(TestKeys.AES_256);
        keys.put("dir", dir);
        JwtKeyConfig kw = config("A256KW");
        kw.setEncryptionMethods(List.of("A256GCM"));
        kw.setSecret(TestKeys.AES_256);
        keys.put("kw", kw);
        return keys;
    }

    Map<String, Object> run(String operation, Object... keyValues) {
        Map<String, Object> parameters = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            parameters.put((String) keyValues[i], keyValues[i + 1]);
        }
        return registry.execute(operation, parameters, true);
    }

    String sign(String key, Map<String, Object> claims) {
        return (String) run("sign", "key", key, "claims", claims).get("token");
    }

    static void assertRejected(Runnable call, String reason, String detail) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("JWT_INVALID");
            assertThat(e.getMessage()).startsWith(reason + ": ").contains(detail);
        });
    }

    // ---------------------------------------------------------------- sign and verify

    @ParameterizedTest
    @CsvSource({
        "rsa,RS256",
        "rsa,PS256",
        "ec,ES256",
        "ec384,ES384",
        "ed,EdDSA",
        "ed,Ed25519",
        "ed-pem,EdDSA",
        "hmac,HS256"
    })
    void signedTokensVerifyWithTheSameKey(String key, String algorithm) {
        Map<String, Object> signed =
                run("sign", "key", key, "algorithm", algorithm, "claims", Map.of("sub", "order-42", "amount", 12));
        String token = (String) signed.get("token");
        assertThat(signed.get("algorithm")).isEqualTo(algorithm);
        assertThat(SignedJWTs.header(token).getAlgorithm().getName()).isEqualTo(algorithm);

        Map<String, Object> verified =
                run("verify", "key", key, "jwt", token, "audience", key.equals("rsa") ? "partner" : null);
        assertThat(verified.get("verified")).isEqualTo(true);
        assertThat(verified.get("subject")).isEqualTo("order-42");
        assertThat(verified.get("algorithm")).isEqualTo(algorithm);
        assertThat(verified.get("expiresAt"))
                .isEqualTo(NOW.plus(Duration.ofMinutes(5)).getEpochSecond());
        @SuppressWarnings("unchecked")
        Map<String, Object> claims = (Map<String, Object>) verified.get("claims");
        assertThat(claims).containsEntry("amount", 12L).containsEntry("sub", "order-42");
        assertThat((String) verified.get("claimsJson")).contains("\"sub\":\"order-42\"");
        assertThat((String) verified.get("headerJson")).contains("\"alg\":\"" + algorithm + "\"");
    }

    @Test
    void signAddsIssuedAtExpiryIdIssuerAudienceAndTheKeyId() throws Exception {
        Map<String, Object> result = run("sign", "key", "rsa", "algorithm", "RS256", "claims", Map.of("sub", "s"));
        SignedJWT jwt = SignedJWT.parse((String) result.get("token"));
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        assertThat(claims.getIssueTime().toInstant()).isEqualTo(NOW);
        assertThat(claims.getExpirationTime().toInstant()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        assertThat(claims.getIssuer()).isEqualTo("https://issuer.example");
        assertThat(claims.getAudience()).containsExactly("partner", "backup");
        assertThat(claims.getJWTID()).isEqualTo(result.get("jwtId")).hasSize(36);
        assertThat(jwt.getHeader().getKeyID()).isEqualTo("rsa-1").isEqualTo(result.get("keyId"));
        assertThat(jwt.getHeader().getType()).isEqualTo(JOSEObjectType.JWT);
    }

    @Test
    void expiresInAndGivenClaimsAreUsed() throws Exception {
        String token = (String) run(
                        "sign",
                        "key",
                        "hmac",
                        "expiresIn",
                        "PT10M",
                        "claims",
                        "{\"sub\":\"s\",\"iat\":1780000000,\"jti\":\"fixed\",\"aud\":[\"a\",\"b\"]}")
                .get("token");
        JWTClaimsSet claims = SignedJWT.parse(token).getJWTClaimsSet();
        assertThat(claims.getExpirationTime().toInstant()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(claims.getIssueTime().toInstant().getEpochSecond()).isEqualTo(1780000000L);
        assertThat(claims.getJWTID()).isEqualTo("fixed");
        assertThat(claims.getAudience()).containsExactly("a", "b");
        String bySeconds = (String)
                run("sign", "key", "hmac", "expiresIn", 60, "claims", Map.of()).get("token");
        assertThat(SignedJWT.parse(bySeconds)
                        .getJWTClaimsSet()
                        .getExpirationTime()
                        .toInstant())
                .isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void signRefusesWhatWouldIssueAnUnsafeToken() {
        long now = NOW.getEpochSecond();
        assertThatThrownBy(() -> run("sign", "key", "hmac", "expiresIn", "PT1M", "claims", Map.of("exp", now + 60)))
                .hasMessageContaining("give either the claim 'exp' or the parameter 'expiresIn'");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "expiresIn", "PT25H", "claims", Map.of()))
                .hasMessageContaining("exceeds max-token-lifetime PT24H");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", Map.of("exp", now)))
                .hasMessageContaining("the claim 'exp' is not in the future");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", Map.of("exp", now + 24 * 3600 + 1)))
                .hasMessageContaining("further away than max-token-lifetime");
        // the boundary itself is legal
        run("sign", "key", "hmac", "claims", Map.of("exp", now + 24 * 3600));
        assertThatThrownBy(
                        () -> run("sign", "key", "rsa", "algorithm", "RS256", "claims", Map.of("iss", "someone-else")))
                .hasMessageContaining("the claim 'iss' differs from the issuer configured for key 'rsa'");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", Map.of("exp", "tomorrow")))
                .hasMessageContaining("a registered claim has the wrong type");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "expiresIn", "PT0S", "claims", Map.of()))
                .hasMessageContaining("parameter 'expiresIn' must be positive");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "expiresIn", "soon", "claims", Map.of()))
                .hasMessageContaining("must be an ISO-8601 duration");
        assertThatThrownBy(() -> run("sign", "key", "hmac")).hasMessageContaining("parameter 'claims' is required");
    }

    @Test
    void theAlgorithmMustBeChosenFromTheKeysList() {
        assertThatThrownBy(() -> run("sign", "key", "rsa", "claims", Map.of()))
                .hasMessageContaining("parameter 'algorithm' is required, key 'rsa' allows [RS256, PS256]");
        assertThatThrownBy(() -> run("sign", "key", "rsa", "algorithm", "HS256", "claims", Map.of()))
                .hasMessageContaining("names an algorithm key 'rsa' does not allow; allowed: [RS256, PS256]");
        assertThatThrownBy(() -> run("sign", "key", "enc", "claims", Map.of()))
                .hasMessageContaining("key 'enc' allows no JWS algorithm");
    }

    @Test
    void keysWithoutAPrivateKeyCannotSign() {
        assertThatThrownBy(() -> run("sign", "key", "rsa-public", "claims", Map.of()))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("key 'rsa-public' has no private key and cannot sign");
    }

    @Test
    void aPrivateOnlyEcKeySignsButCannotVerify() {
        String token = sign("ec-private", Map.of("sub", "s"));
        assertThat(run("verify", "key", "ec", "jwt", token).get("verified")).isEqualTo(true);
        assertThatThrownBy(() -> run("verify", "key", "ec-private", "jwt", token))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("key 'ec-private' has no public key and cannot verify");
    }

    @Test
    void ed25519MatchesTheRfc8037TestVector() throws Exception {
        // RFC 8037 appendix A.1 key, A.4 signature: Ed25519 is deterministic, so the signature must be identical
        String jwk = "{\"kty\":\"OKP\",\"crv\":\"Ed25519\",\"d\":\"nWGxne_9WmC6hEr0kuwsxERJxWl7MmkZcDusAxyuf2A\","
                + "\"x\":\"11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo\"}";
        String expected = "eyJhbGciOiJFZERTQSJ9.RXhhbXBsZSBvZiBFZDI1NTE5IHNpZ25pbmc."
                + "hgyY0il_MGCjP0JzlnLWG1PPOt7-09PGcvMg3AIbQR6dWbhijcNR4ki4iylGjg5BhVsPt9g7sVvpAr_MuM0KAg";
        JwtKeyConfig config = config("EdDSA");
        config.setJwk(jwk);
        var key = io.github.kthoms.operaton.connector.jwt.internal.ResolvedKey.of("rfc", config, clock);
        assertThat(key.name()).isEqualTo("rfc");
        com.nimbusds.jose.JWSObject object = new com.nimbusds.jose.JWSObject(
                new JWSHeader(JWSAlgorithm.EdDSA), new com.nimbusds.jose.Payload("Example of Ed25519 signing"));
        object.sign(Ed25519Probe.signer(jwk));
        assertThat(object.serialize()).isEqualTo(expected);
        assertThat(com.nimbusds.jose.JWSObject.parse(expected).verify(Ed25519Probe.verifier(jwk)))
                .isTrue();
        assertThat(com.nimbusds.jose.JWSObject.parse(expected.substring(0, expected.length() - 2) + "AA")
                        .verify(Ed25519Probe.verifier(jwk)))
                .isFalse();
    }

    // ---------------------------------------------------------------- refusals

    @Test
    void anUnsecuredTokenIsRejected() {
        String token = new PlainJWT(new JWTClaimsSet.Builder()
                        .subject("s")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build())
                .serialize();
        assertRejected(() -> run("verify", "key", "hmac", "jwt", token), "unsecured", "alg none");
        // the signature part removed from a signed token: a JWS without signature is not a JWS
        String stripped = sign("hmac", Map.of("sub", "s"));
        String noSignature = stripped.substring(0, stripped.lastIndexOf('.') + 1);
        assertRejected(() -> run("verify", "key", "hmac", "jwt", noSignature), "malformed", "compact JWS");
        // the header of a signed token replaced by alg none, signature kept
        String noneHeader =
                com.nimbusds.jose.util.Base64URL.encode("{\"alg\":\"none\"}").toString();
        String relabelled = noneHeader + stripped.substring(stripped.indexOf('.'));
        assertThatThrownBy(() -> run("verify", "key", "hmac", "jwt", relabelled))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("JWT_INVALID"));
    }

    @Test
    void hmacSignedWithTheRsaPublicKeyIsRejected() throws Exception {
        // algorithm confusion: the attacker knows the public key and uses it as the HMAC secret
        SignedJWT forged = new SignedJWT(
                new JWSHeader(JWSAlgorithm.HS256),
                new JWTClaimsSet.Builder()
                        .subject("admin")
                        .issuer("https://issuer.example")
                        .audience("partner")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        forged.sign(new MACSigner(pem(RSA.getPublic()).getBytes(StandardCharsets.US_ASCII)));
        assertRejected(
                () -> run("verify", "key", "rsa", "jwt", forged.serialize()),
                "algorithm-not-allowed",
                "allowed: [RS256, PS256]");
        SignedJWT forgedDer = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), forged.getJWTClaimsSet());
        forgedDer.sign(new MACSigner(RSA.getPublic().getEncoded()));
        assertRejected(
                () -> run("verify", "key", "rsa-public", "jwt", forgedDer.serialize()),
                "algorithm-not-allowed",
                "[RS256]");
    }

    @Test
    void anRsaAlgorithmAgainstAnEcKeyIsRejected() throws Exception {
        SignedJWT rs = new SignedJWT(
                new JWSHeader(JWSAlgorithm.RS256),
                new JWTClaimsSet.Builder()
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        rs.sign(new RSASSASigner(RSA.getPrivate()));
        assertRejected(() -> run("verify", "key", "ec", "jwt", rs.serialize()), "algorithm-not-allowed", "[ES256]");
    }

    @Test
    void aKeyEmbeddedInTheTokenHeaderIsIgnored() throws Exception {
        // the attacker signs with their own key and puts its public half into the jwk header (RFC 7515 4.1.3)
        JWK own = TestKeys.rsaJwk(TestKeys.RSA_OTHER, null, true);
        SignedJWT forged = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .jwk(own.toPublicJWK())
                        .jwkURL(java.net.URI.create("https://attacker.example/jwks.json"))
                        .build(),
                new JWTClaimsSet.Builder()
                        .subject("admin")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        forged.sign(new RSASSASigner(TestKeys.RSA_OTHER.getPrivate()));
        assertRejected(
                () -> run("verify", "key", "rsa-public", "jwt", forged.serialize()),
                "bad-signature",
                "does not verify with key 'rsa-public'");
    }

    @Test
    void anAlgorithmTheKeyDoesNotListIsRejectedEvenWithAValidSignature() throws Exception {
        SignedJWT ps = new SignedJWT(
                new JWSHeader(JWSAlgorithm.PS256),
                new JWTClaimsSet.Builder()
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        ps.sign(new RSASSASigner(RSA.getPrivate()));
        assertRejected(
                () -> run("verify", "key", "rsa-public", "jwt", ps.serialize()), "algorithm-not-allowed", "[RS256]");
    }

    @Test
    void aTamperedTokenIsRejected() {
        String token = sign("hmac", Map.of("sub", "alice"));
        String[] parts = token.split("\\.");
        String payload =
                com.nimbusds.jose.util.Base64URL.encode("{\"sub\":\"mallory\"}").toString();
        assertRejected(
                () -> run("verify", "key", "hmac", "jwt", parts[0] + "." + payload + "." + parts[2]),
                "bad-signature",
                "does not verify with key 'hmac'");
        String other = sign("ec", Map.of("sub", "s"));
        assertRejected(() -> run("verify", "key", "ec384", "jwt", other), "algorithm-not-allowed", "[ES384]");
    }

    @Test
    void aMismatchedKeyIdIsRejected() throws Exception {
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("other").build(),
                new JWTClaimsSet.Builder()
                        .issuer("https://issuer.example")
                        .audience("partner")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        jwt.sign(new RSASSASigner(RSA.getPrivate()));
        assertRejected(
                () -> run("verify", "key", "rsa", "jwt", jwt.serialize()),
                "unknown-key",
                "kid does not match key 'rsa'");
    }

    @Test
    void criticalHeadersAndForeignTypesAreRejected() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().subject("s").build();
        SignedJWT crit = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256)
                        .criticalParams(java.util.Set.of("exp"))
                        .customParam("exp", 1)
                        .build(),
                claims);
        crit.sign(new MACSigner(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8)));
        assertRejected(() -> run("verify", "key", "hmac", "jwt", crit.serialize()), "unsupported-header", "crit");

        SignedJWT typed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.HS256)
                        .type(new JOSEObjectType("at+jwt"))
                        .build(),
                new JWTClaimsSet.Builder()
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        typed.sign(new MACSigner(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8)));
        assertRejected(
                () -> run("verify", "key", "hmac", "jwt", typed.serialize()), "type-not-allowed", "typ is not JWT");
        assertThat(run("verify", "key", "typed", "jwt", typed.serialize()).get("verified"))
                .isEqualTo(true);
        String plainJwt = sign("hmac", Map.of("exp", NOW.getEpochSecond() + 60));
        assertRejected(() -> run("verify", "key", "typed", "jwt", plainJwt), "type-not-allowed", "[at+jwt]");
    }

    @Test
    void malformedAndOversizedTokensAreRejected() {
        assertRejected(() -> run("verify", "key", "hmac", "jwt", "not-a-token"), "malformed", "compact JWS or JWE");
        assertRejected(() -> run("decode", "jwt", "a.b.c"), "malformed", "compact JWS or JWE");
        String tooLong = "a".repeat(65_537);
        assertRejected(() -> run("verify", "key", "hmac", "jwt", tooLong), "too-long", "longer than 65536");
        String atLimit = "a".repeat(65_536);
        assertRejected(() -> run("verify", "key", "hmac", "jwt", atLimit), "malformed", "compact");
    }

    // ---------------------------------------------------------------- claims checks

    @Test
    void expiryIsCheckedWithTheClockSkewAtTheBoundary() {
        String token = sign("hmac", Map.of("exp", NOW.getEpochSecond() + 10));
        clock.set(NOW.plusSeconds(10 + 60)); // exactly exp + skew: still accepted
        assertThat(run("verify", "key", "hmac", "jwt", token).get("verified")).isEqualTo(true);
        clock.set(NOW.plusSeconds(10 + 61));
        assertRejected(() -> run("verify", "key", "hmac", "jwt", token), "expired", "clock skew of PT1M");
    }

    @Test
    void notBeforeIsCheckedWithTheClockSkewAtTheBoundary() {
        String token = sign("hmac", Map.of("nbf", NOW.getEpochSecond() + 120, "exp", NOW.getEpochSecond() + 600));
        clock.set(NOW.plusSeconds(59));
        assertRejected(() -> run("verify", "key", "hmac", "jwt", token), "not-yet-valid", "nbf");
        clock.set(NOW.plusSeconds(60)); // nbf - skew
        assertThat(run("verify", "key", "hmac", "jwt", token).get("verified")).isEqualTo(true);
    }

    @Test
    void issuerAndAudienceAreChecked() throws Exception {
        String token = (String) run("sign", "key", "rsa", "algorithm", "RS256", "claims", Map.of("aud", "backup"))
                .get("token");
        assertThat(run("verify", "key", "rsa", "jwt", token).get("issuer")).isEqualTo("https://issuer.example");
        assertRejected(
                () -> run("verify", "key", "rsa", "jwt", token, "audience", "partner"),
                "audience-mismatch",
                "[partner]");
        assertThatThrownBy(() -> run("verify", "key", "rsa", "jwt", token, "audience", "stranger"))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("names an audience that is not configured for key 'rsa'");
        assertThatThrownBy(() -> run("verify", "key", "rsa", "jwt", token, "issuer", "https://other.example"))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("parameter 'issuer' differs from the issuer configured for key 'rsa'");

        SignedJWT foreign = new SignedJWT(
                new JWSHeader(JWSAlgorithm.RS256),
                new JWTClaimsSet.Builder()
                        .issuer("https://other.example")
                        .audience("partner")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        foreign.sign(new RSASSASigner(RSA.getPrivate()));
        assertRejected(
                () -> run("verify", "key", "rsa", "jwt", foreign.serialize()),
                "issuer-mismatch",
                "expected issuer 'https://issuer.example'");
        // a key without configured issuer and audience checks what the call asks for
        String hmacToken = sign("hmac", Map.of("iss", "a", "aud", "b"));
        assertThat(run("verify", "key", "hmac", "jwt", hmacToken, "issuer", "a", "audience", List.of("x", "b"))
                        .get("verified"))
                .isEqualTo(true);
        assertRejected(() -> run("verify", "key", "hmac", "jwt", hmacToken, "issuer", "z"), "issuer-mismatch", "'z'");
    }

    @Test
    void requiredClaimsAndExpirationAreEnforced() throws Exception {
        SignedJWT noExp = new SignedJWT(
                new JWSHeader(JWSAlgorithm.RS256),
                new JWTClaimsSet.Builder()
                        .issuer("https://issuer.example")
                        .audience("partner")
                        .build());
        noExp.sign(new RSASSASigner(RSA.getPrivate()));
        assertRejected(() -> run("verify", "key", "rsa", "jwt", noExp.serialize()), "missing-claim", "'exp'");
        String hmacToken = sign("hmac", Map.of("sub", "s"));
        assertRejected(
                () -> run("verify", "key", "hmac", "jwt", hmacToken, "requiredClaims", "sub,orderId"),
                "missing-claim",
                "'orderId'");
        SignedJWT hmacNoExp = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder().build());
        hmacNoExp.sign(new MACSigner(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8)));
        // require-expiration=false on this key
        assertThat(run("verify", "key", "hmac", "jwt", hmacNoExp.serialize()).get("expiresAt"))
                .isNull();
    }

    // ---------------------------------------------------------------- encrypt and decrypt

    @ParameterizedTest
    @CsvSource({
        "enc,RSA-OAEP-256,A256GCM",
        "enc,RSA-OAEP,A128CBC-HS256",
        "ecdh,ECDH-ES+A128KW,A128GCM",
        "dir,dir,A256GCM",
        "kw,A256KW,A256GCM"
    })
    void encryptedClaimsDecryptWithTheKey(String key, String algorithm, String method) {
        Map<String, Object> encrypted = run(
                "encrypt",
                "key",
                key,
                "algorithm",
                algorithm,
                "encryptionMethod",
                method,
                "claims",
                Map.of("sub", "order-42"));
        String token = (String) encrypted.get("token");
        assertThat(token.split("\\.")).hasSize(5);
        assertThat(encrypted.get("algorithm")).isEqualTo(algorithm);
        assertThat(encrypted.get("encryptionMethod")).isEqualTo(method);
        Map<String, Object> decrypted = run("decrypt", "key", key, "jwt", token);
        assertThat(decrypted.get("subject")).isEqualTo("order-42");
        assertThat(decrypted.get("nested")).isEqualTo(false);
        assertThat(decrypted.get("algorithm")).isEqualTo(algorithm);
        assertThat(decrypted.get("encryptionMethod")).isEqualTo(method);
    }

    @Test
    void aSignedTokenIsNestedAndComesBackForVerification() {
        String signed = sign("ec", Map.of("sub", "order-42"));
        Map<String, Object> encrypted = run("encrypt", "key", "enc-public", "jwt", signed);
        assertThat(encrypted.get("keyId")).isEqualTo("enc-1");
        assertThat(encrypted.get("expiresAt")).isNull();
        Map<String, Object> decrypted = run("decrypt", "key", "enc", "jwt", encrypted.get("token"));
        assertThat(decrypted.get("nested")).isEqualTo(true);
        assertThat(decrypted.get("nestedToken")).isEqualTo(signed);
        assertThat(decrypted).doesNotContainKey("claims");
        assertThat(run("verify", "key", "ec", "jwt", decrypted.get("nestedToken"))
                        .get("subject"))
                .isEqualTo("order-42");
    }

    @Test
    void claimChecksGivenToDecryptAreRefusedForANestedTokenInsteadOfIgnored() {
        String signed = sign("ec", Map.of("sub", "order-42"));
        String encrypted =
                (String) run("encrypt", "key", "enc-public", "jwt", signed).get("token");
        for (String parameter : List.of("issuer", "audience", "requiredClaims")) {
            assertThatThrownBy(() -> run("decrypt", "key", "enc", "jwt", encrypted, parameter, "x"))
                    .isInstanceOf(BpmnError.class)
                    .hasMessageContaining("wrong-form: the token is a nested JWT: parameter '" + parameter + "'");
        }
    }

    @Test
    void encryptChecksItsParameters() {
        assertThatThrownBy(() -> run("encrypt", "key", "enc-public"))
                .hasMessageContaining("give exactly one of the parameters 'claims' and 'jwt'");
        assertThatThrownBy(() -> run("encrypt", "key", "enc-public", "claims", Map.of(), "jwt", "x"))
                .hasMessageContaining("give exactly one of the parameters 'claims' and 'jwt'");
        assertThatThrownBy(() -> run("encrypt", "key", "enc-public", "jwt", "not-a-jws"))
                .hasMessageContaining("parameter 'jwt' is not a signed JWT");
        assertThatThrownBy(() -> run("encrypt", "key", "enc", "claims", Map.of()))
                .hasMessageContaining("parameter 'algorithm' is required, key 'enc' allows [RSA-OAEP-256, RSA-OAEP]");
        assertThatThrownBy(() -> run("encrypt", "key", "enc", "algorithm", "RSA-OAEP-256", "claims", Map.of()))
                .hasMessageContaining("parameter 'encryptionMethod' is required");
        assertThatThrownBy(() -> run("encrypt", "key", "hmac", "claims", Map.of()))
                .hasMessageContaining("key 'hmac' allows no JWE algorithm");
    }

    @Test
    void decryptRejectsWhatItMustNotOpen() throws Exception {
        String token = (String) run("encrypt", "key", "enc-public", "claims", Map.of("sub", "s"))
                .get("token");
        // another key of the right type
        JwtKeyConfig wrong = config("RSA-OAEP-256");
        wrong.setEncryptionMethods(List.of("A256GCM"));
        wrong.setPem(pem(RSA.getPrivate()));
        JwtKeyRegistry other = new JwtKeyRegistry(Map.of("wrong", wrong), null, 2000, clock);
        assertThatThrownBy(() -> other.execute("decrypt", Map.of("jwt", token), true))
                .isInstanceOfSatisfying(
                        BpmnError.class,
                        e -> assertThat(e.getMessage())
                                .startsWith("decryption-failed: the token cannot be decrypted with key 'wrong'"));
        assertThatThrownBy(() -> run("decrypt", "key", "enc-public", "jwt", token))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("key 'enc-public' has no private key and cannot decrypt");
        assertRejected(() -> run("decrypt", "key", "dir", "jwt", token), "algorithm-not-allowed", "[dir]");
        assertRejected(
                () -> run("decrypt", "key", "enc", "jwt", sign("hmac", Map.of())), "wrong-form", "not encrypted");
        assertRejected(() -> run("verify", "key", "hmac", "jwt", token), "wrong-form", "decrypt it with jwt-decrypt");

        EncryptedJWT zipped = new EncryptedJWT(
                new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A256GCM)
                        .compressionAlgorithm(CompressionAlgorithm.DEF)
                        .build(),
                new JWTClaimsSet.Builder().subject("s").build());
        zipped.encrypt(new RSAEncrypter((RSAPublicKey) RSA_OTHER.getPublic()));
        assertRejected(() -> run("decrypt", "key", "enc", "jwt", zipped.serialize()), "unsupported-header", "zip");

        EncryptedJWT wrongEnc = new EncryptedJWT(
                new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A192GCM).build(),
                new JWTClaimsSet.Builder().subject("s").build());
        wrongEnc.encrypt(new RSAEncrypter((RSAPublicKey) RSA_OTHER.getPublic()));
        assertRejected(
                () -> run("decrypt", "key", "enc", "jwt", wrongEnc.serialize()),
                "algorithm-not-allowed",
                "encryption method");
    }

    @Test
    void aStaticKeyWithoutAudienceRefusesATokenThatNamesAnAudience() {
        String named = sign("hmac", Map.of("aud", "someone-else"));
        assertRejected(
                () -> run("verify", "key", "hmac", "jwt", named), "audience-mismatch", "has no audience configured");
        // a token without aud has no recipients to confuse; the call may still name the audience it accepts
        assertThat(run("verify", "key", "hmac", "jwt", sign("hmac", Map.of("sub", "s")))
                        .get("verified"))
                .isEqualTo(true);
        assertThat(run("verify", "key", "hmac", "jwt", named, "audience", "someone-else")
                        .get("verified"))
                .isEqualTo(true);
        JwtKeyConfig any = config("HS256");
        any.setSecret(TestKeys.SECRET);
        any.setRequireExpiration(false);
        any.setAllowAnyAudience(true);
        JwtKeyRegistry anyAudience = new JwtKeyRegistry(Map.of("any", any), "any", 2000, clock);
        assertThat(anyAudience.execute("verify", Map.of("jwt", named), true).get("verified"))
                .isEqualTo(true);
        // the same rule for decrypt of a non-nested token
        JwtKeyConfig dir = config("dir");
        dir.setEncryptionMethods(List.of("A256GCM"));
        dir.setSecret(TestKeys.AES_256);
        JwtKeyRegistry encrypting = new JwtKeyRegistry(Map.of("dir", dir), "dir", 2000, clock);
        String token = (String) encrypting
                .execute("encrypt", Map.of("claims", Map.of("aud", "x", "exp", NOW.getEpochSecond() + 60)), true)
                .get("token");
        assertThatThrownBy(() -> encrypting.execute("decrypt", Map.of("jwt", token), true))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getMessage()).startsWith("audience-mismatch: "));
    }

    @Test
    void aTamperedOrMalformedJweIsRejectedWithoutLeakingTheToken() {
        for (String key : List.of("enc", "dir")) {
            String encryptKey = key.equals("enc") ? "enc-public" : "dir";
            String token = (String) run("encrypt", "key", encryptKey, "claims", Map.of("sub", "s"))
                    .get("token");
            String[] parts = token.split("\\.");
            assertThat(parts).hasSize(5);
            for (int part : new int[] {1, 2, 3, 4}) {
                if (parts[part].isEmpty()) {
                    continue; // "dir" has no encrypted key
                }
                String[] copy = parts.clone();
                char first = copy[part].charAt(0);
                copy[part] = (first == 'A' ? 'B' : 'A') + copy[part].substring(1);
                String tampered = String.join(".", copy);
                assertThatThrownBy(() -> run("decrypt", "key", key, "jwt", tampered))
                        .isInstanceOfSatisfying(
                                BpmnError.class,
                                e -> assertThat(e.getMessage())
                                        .startsWith("decryption-failed: ")
                                        .doesNotContain(tampered));
            }
            String sixParts = token + ".AAAA";
            assertThatThrownBy(() -> run("decrypt", "key", key, "jwt", sixParts))
                    .isInstanceOfSatisfying(
                            BpmnError.class,
                            e -> assertThat(e.getMessage())
                                    .startsWith("malformed: ")
                                    .doesNotContain(sixParts));
        }
    }

    @Test
    void decryptedClaimsAreCheckedLikeVerifiedOnes() {
        String token = (String) run("encrypt", "key", "enc-public", "claims", Map.of("sub", "s"))
                .get("token");
        clock.advance(Duration.ofMinutes(5).plusSeconds(61));
        assertRejected(() -> run("decrypt", "key", "enc", "jwt", token), "expired", "exp");
    }

    @Test
    void signCanNarrowTheConfiguredAudienceButNeverWidenIt() throws Exception {
        // the key 'rsa' is configured for [partner, backup]
        JWTClaimsSet one = SignedJWT.parse(
                        (String) run("sign", "key", "rsa", "algorithm", "RS256", "claims", Map.of("aud", "backup"))
                                .get("token"))
                .getJWTClaimsSet();
        assertThat(one.getAudience()).containsExactly("backup");
        JWTClaimsSet both = SignedJWT.parse((String) run(
                                "sign",
                                "key",
                                "rsa",
                                "algorithm",
                                "RS256",
                                "claims",
                                Map.of("aud", List.of("backup", "partner")))
                        .get("token"))
                .getJWTClaimsSet();
        assertThat(both.getAudience()).containsExactly("backup", "partner");

        for (Object widened : List.of("stranger", List.of("partner", "stranger"), List.of(), 42, List.of(1))) {
            assertThatThrownBy(() -> run("sign", "key", "rsa", "algorithm", "RS256", "claims", Map.of("aud", widened)))
                    .as("aud %s", widened)
                    .isInstanceOf(JwtConnectorException.class)
                    .hasMessageStartingWith("jwt-sign: the claim 'aud'");
        }
        assertThatThrownBy(() -> run("sign", "key", "rsa", "algorithm", "RS256", "claims", Map.of("aud", "stranger")))
                .hasMessageContaining("a key issues tokens only for its own audiences [partner, backup]");
        // a key without configured audience leaves the claim to the caller
        assertThat(SignedJWT.parse((String) run("sign", "key", "hmac", "claims", Map.of("aud", "anyone"))
                                .get("token"))
                        .getJWTClaimsSet()
                        .getAudience())
                .containsExactly("anyone");
    }

    @Test
    void anIssueTimeInTheFutureBeyondTheSkewIsRejected() {
        // key 'hmac': require-expiration=false, default skew 60 s
        String atBoundary = sign("hmac", Map.of("iat", NOW.plusSeconds(60).getEpochSecond()));
        assertThat(run("verify", "key", "hmac", "jwt", atBoundary).get("verified"))
                .isEqualTo(true);
        String beyond = sign("hmac", Map.of("iat", NOW.plusSeconds(61).getEpochSecond()));
        assertRejected(
                () -> run("verify", "key", "hmac", "jwt", beyond), "not-yet-valid", "issued in the future (iat)");
        clock.advance(Duration.ofSeconds(1));
        assertThat(run("verify", "key", "hmac", "jwt", beyond).get("verified")).isEqualTo(true);
    }

    @Test
    void decryptChecksTheTypeLikeVerify() throws Exception {
        EncryptedJWT typed = new EncryptedJWT(
                new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A256GCM)
                        .type(new JOSEObjectType("at+jwt"))
                        .build(),
                new JWTClaimsSet.Builder()
                        .subject("s")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        typed.encrypt(new RSAEncrypter((RSAPublicKey) RSA_OTHER.getPublic()));
        assertRejected(
                () -> run("decrypt", "key", "enc", "jwt", typed.serialize()), "type-not-allowed", "typ is not JWT");
        EncryptedJWT plain = new EncryptedJWT(
                new JWEHeader.Builder(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A256GCM)
                        .type(JOSEObjectType.JWT)
                        .build(),
                new JWTClaimsSet.Builder()
                        .subject("s")
                        .expirationTime(Date.from(NOW.plusSeconds(60)))
                        .build());
        plain.encrypt(new RSAEncrypter((RSAPublicKey) RSA_OTHER.getPublic()));
        assertThat(run("decrypt", "key", "enc", "jwt", plain.serialize()).get("subject"))
                .isEqualTo("s");
    }

    // ---------------------------------------------------------------- decode

    @Test
    void decodeReadsWithoutVerifyingAndSaysSo() {
        String token = sign("hmac", Map.of("sub", "s", "role", "admin"));
        Map<String, Object> decoded = run("decode", "jwt", token);
        assertThat(decoded.get("verified")).isEqualTo(false);
        assertThat(decoded.get("encrypted")).isEqualTo(false);
        assertThat(decoded.get("subject")).isEqualTo("s");
        assertThat((String) decoded.get("claimsJson")).contains("\"role\":\"admin\"");
        String unsecured = new PlainJWT(new JWTClaimsSet.Builder().subject("p").build()).serialize();
        Map<String, Object> plain = run("decode", "jwt", unsecured);
        assertThat(plain.get("algorithm")).isEqualTo("none");
        assertThat(plain.get("verified")).isEqualTo(false);
        String encrypted = (String) run("encrypt", "key", "enc-public", "claims", Map.of("sub", "s"))
                .get("token");
        Map<String, Object> jwe = run("decode", "jwt", encrypted);
        assertThat(jwe.get("encrypted")).isEqualTo(true);
        assertThat(jwe.get("encryptionMethod")).isEqualTo("A256GCM");
        assertThat(jwe).doesNotContainKey("claims");
        assertThatThrownBy(() -> run("decode", "jwt", token, "key", "hmac"))
                .hasMessageContaining("jwt-decode: unknown parameter 'key'");
    }

    // ---------------------------------------------------------------- parameters

    @Test
    void credentialLikeParametersAreRefusedWithoutTheirValue() {
        for (String name : List.of("token", "secret", "pem", "jwk", "privateKey", "jwksUrl", "url", "password")) {
            assertThatThrownBy(() -> run("verify", "key", "hmac", "jwt", "x", name, "s3cr3t-value"))
                    .isInstanceOf(JwtConnectorException.class)
                    .hasMessageContaining("parameter '" + name + "' is not accepted")
                    .hasMessageNotContaining("s3cr3t");
        }
    }

    @Test
    void unknownParametersAndKeysFailTheConnector() {
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", Map.of(), "subject", "x"))
                .hasMessageContaining("jwt-sign: unknown parameter 'subject'; known parameters: [algorithm, claims,"
                        + " expiresIn, key]");
        assertThatThrownBy(() -> run("sign", "key", "-----BEGIN PRIVATE KEY-----", "claims", Map.of()))
                .hasMessageContaining("unknown JWT key (parameter 'key'); configured: [rsa,")
                .hasMessageNotContaining("BEGIN");
        assertThat(run("sign", "algorithm", "RS256", "claims", Map.of()).get("keyId"))
                .as("the default key")
                .isEqualTo("rsa-1");
        assertThatThrownBy(() -> registry.execute("unknown", Map.of(), true))
                .hasMessageContaining("Unknown JWT operation 'unknown'");
    }

    @Test
    void claimsMustBeJsonValuesOfBoundedSizeAndDepth() {
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", Map.of("when", new Date())))
                .hasMessageContaining(
                        "claim 'claims.when' must be text, a number, a boolean, a map or a list, was Date");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", "[1,2]"))
                .hasMessageContaining("parameter 'claims' must be a map or a JSON object text");
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", Map.of("big", "x".repeat(70_000))))
                .hasMessageContaining("is longer than 65536 characters as JSON");
        Map<String, Object> deep = new HashMap<>();
        Map<String, Object> current = deep;
        for (int i = 1; i < 64; i++) {
            Map<String, Object> next = new HashMap<>();
            current.put("n", next);
            current = next;
        }
        assertThat(run("sign", "key", "hmac", "claims", deep).get("token"))
                .as("64 levels are legal")
                .isNotNull();
        current.put("n", new HashMap<>());
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", deep))
                .hasMessageContaining("nested deeper than 64 levels");
        String deepJson = "{\"n\":".repeat(64) + "{}" + "}".repeat(64);
        assertThatThrownBy(() -> run("sign", "key", "hmac", "claims", deepJson))
                .hasMessageContaining("nested deeper than 64 levels");
    }

    @Test
    void messagesNeverContainTheTokenOrTheSecret() {
        String token = sign("hmac", Map.of("sub", "confidential-subject"));
        clock.advance(Duration.ofHours(1));
        assertThatThrownBy(() -> run("verify", "key", "hmac", "jwt", token))
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain(token)
                        .doesNotContain("confidential-subject")
                        .doesNotContain(TestKeys.SECRET));
    }
}
