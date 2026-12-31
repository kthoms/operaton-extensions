/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static io.github.kthoms.operaton.connector.jwt.TestKeys.EC_P256;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.EC_P384;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.RSA;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.RSA_OTHER;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.config;
import static io.github.kthoms.operaton.connector.jwt.TestKeys.pem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Startup validation: every invalid key configuration stops the engine with a message naming the property. */
class ConfigTest {

    private static JwtKeyRegistry registry(JwtKeyConfig config) {
        return new JwtKeyRegistry(Map.of("k", config), null, 2000);
    }

    private static JwtKeyConfig rsaPublic(String algorithms) {
        JwtKeyConfig config = config(algorithms);
        config.setPem(pem(RSA.getPublic()));
        return config;
    }

    @Test
    void aSecretIsUsedExactlyAsConfigured() {
        JwtKeyConfig config = TestKeys.config("HS256");
        // 30 characters and two spaces: 32 bytes, the legal boundary; trimmed it would be 30 and refused
        String secret = " 0123456789abcdef0123456789abc ";
        config.setSecret(secret + " ");
        assertThat(config.getSecret()).isEqualTo(secret + " ");
        registry(config);
        config.setSecret("   ");
        assertThat(config.getSecret()).as("a blank secret is no secret").isNull();
    }

    @Test
    void aKeyNeedsExactlyOneSource() {
        JwtKeyConfig none = config("RS256");
        assertThatThrownBy(() -> registry(none))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("needs exactly one of operaton.extensions.connector.jwt.keys.k.jwk")
                .hasMessageContaining("0 are set");
        JwtKeyConfig two = rsaPublic("RS256");
        two.setSecret(TestKeys.SECRET);
        assertThatThrownBy(() -> registry(two)).hasMessageContaining("2 are set");
    }

    @ParameterizedTest
    @ValueSource(strings = {"none", "NONE", "RSA1_5", "PBES2-HS256+A128KW", "ES256K", "Ed448"})
    void insecureOrUnsupportedAlgorithmsAreRefused(String algorithm) {
        assertThatThrownBy(() -> registry(rsaPublic(algorithm)))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining(
                        "operaton.extensions.connector.jwt.keys.k.algorithms: " + algorithm + " is refused");
    }

    @Test
    void anUnknownAlgorithmIsRefused() {
        assertThatThrownBy(() -> registry(rsaPublic("RS999")))
                .hasMessageContaining("unknown algorithm 'RS999'; supported: [HS256");
    }

    @Test
    void algorithmsAreRequired() {
        JwtKeyConfig config = new JwtKeyConfig();
        config.setSecret(TestKeys.SECRET);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.algorithms is required");
    }

    @Test
    void hmacWithAnRsaKeyIsRefusedAtStartup() {
        // the classic algorithm confusion: an HMAC "verified" with the RSA public key as secret
        assertThatThrownBy(() -> registry(rsaPublic("RS256,HS256")))
                .hasMessageContaining(
                        "HS256 needs a shared secret, not an RSA key; the key is an RSA key of 2048 bits");
    }

    @Test
    void rsaAlgorithmsWithASecretAreRefused() {
        JwtKeyConfig config = config("RS256");
        config.setSecret(TestKeys.SECRET);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("RS256 needs an RSA key, not a shared secret");
    }

    @Test
    void ecAlgorithmsMustMatchTheCurve() {
        JwtKeyConfig config = config("ES256");
        config.setPem(pem(EC_P384.getPublic()));
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("ES256 needs an EC key on P-256, not an EC key on P-384");
        JwtKeyConfig fitting = config("ES384");
        fitting.setPem(pem(EC_P384.getPublic()));
        assertThatCode(() -> registry(fitting)).doesNotThrowAnyException();
    }

    @Test
    void anHmacSecretMustBeAsLongAsTheHash() {
        JwtKeyConfig config = config("HS256");
        config.setSecret("0123456789abcdef0123456789abcde"); // 31 bytes
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("HS256 needs a secret of at least 32 bytes, the secret has 31");
        config.setSecret("0123456789abcdef0123456789abcdef"); // 32 bytes: the boundary is legal
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
        JwtKeyConfig hs512 = config("HS512");
        hs512.setSecret(TestKeys.SECRET);
        assertThatThrownBy(() -> registry(hs512)).hasMessageContaining("HS512 needs a secret of at least 64 bytes");
    }

    @Test
    void rsaKeysBelow2048BitsAreRefused() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        JwtKeyConfig config = config("RS256");
        config.setPem(pem(generator.generateKeyPair().getPublic()));
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("RS256 needs an RSA key of at least 2048 bits, not 1024");
    }

    @Test
    void directEncryptionNeedsASecretOfTheContentKeyLength() {
        JwtKeyConfig config = config("dir");
        config.setEncryptionMethods(List.of("A128GCM"));
        config.setSecret(TestKeys.AES_256);
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("dir with A128GCM needs a secret of exactly 16 bytes, the secret has 32");
        config.setEncryptionMethods(List.of("A256GCM"));
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
    }

    @Test
    void keyWrappingNeedsASecretOfTheWrapLength() {
        JwtKeyConfig config = config("A128KW");
        config.setEncryptionMethods(List.of("A256GCM"));
        config.setSecret(TestKeys.AES_256);
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("A128KW needs a secret of exactly 16 bytes, the secret has 32");
    }

    @Test
    void jweAlgorithmsNeedEncryptionMethodsAndTheOtherWayRound() {
        JwtKeyConfig config = config("RSA-OAEP-256");
        config.setPem(pem(RSA.getPublic()));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.encryption-methods is required");
        JwtKeyConfig signing = rsaPublic("RS256");
        signing.setEncryptionMethods(List.of("A256GCM"));
        assertThatThrownBy(() -> registry(signing)).hasMessageContaining("lists no JWE algorithm");
        config.setEncryptionMethods(List.of("XC20P"));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("XC20P is refused");
        config.setEncryptionMethods(List.of("A999GCM"));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("unknown method 'A999GCM'");
    }

    @Test
    void aJwkSetCannotBeUsedWithSymmetricAlgorithms() {
        JwtKeyConfig config = config("HS256");
        config.setJwksUrl("https://partner.example/jwks.json");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("HS256 is symmetric and cannot be used with a JWK set");
    }

    @Test
    void aJwksUrlMustBeHttpsUnlessInsecureHttpIsAllowed() {
        JwtKeyConfig config = config("RS256");
        config.setJwksUrl("http://partner.example/jwks.json");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("k.jwks-url must be https; http is accepted only with"
                        + " operaton.extensions.connector.jwt.keys.k.allow-insecure-http=true");
        config.setAllowInsecureHttp(true);
        config.setIssuer("https://partner.example");
        config.setAudience(List.of("operaton"));
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
        config.setJwksUrl("ftp://partner.example/jwks.json");
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("jwks-url must be an https URL");
        config.setJwksUrl("https://user:pw@partner.example/jwks.json");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("must not contain user info")
                .hasMessageNotContaining("pw");
        config.setJwksUrl("/jwks.json");
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("absolute https URL");
    }

    @Test
    void durationsAreBounded() {
        JwtKeyConfig config = rsaPublic("RS256");
        config.setClockSkew(Duration.ofMinutes(11));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.clock-skew must be between PT0S and PT10M");
        config.setClockSkew(Duration.ofMinutes(10));
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
        config.setClockSkew(Duration.ofSeconds(-1));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.clock-skew must be between");
        config.setClockSkew(Duration.ZERO);
        config.setTokenLifetime(Duration.ofHours(25));
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("k.token-lifetime must be between PT1S and PT24H");
        config.setTokenLifetime(Duration.ofMinutes(5));
        config.setMaxTokenLifetime(Duration.ofDays(367));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.max-token-lifetime must be between");
        config.setMaxTokenLifetime(Duration.ofHours(1));
        config.setRequestTimeout(Duration.ofMinutes(3));
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("k.request-timeout must be between PT1S and PT2M");
        config.setRequestTimeout(Duration.ofSeconds(5));
        config.setJwksCacheTtl(Duration.ZERO);
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("k.jwks-cache-ttl must be between PT1S and PT24H");
        config.setJwksCacheTtl(Duration.ofMinutes(1));
        config.setJwksRefreshMinInterval(Duration.ofMinutes(2));
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("k.jwks-refresh-min-interval must be between PT1S and PT1M");
        config.setRequestTimeout(null);
        config.setJwksRefreshMinInterval(Duration.ofSeconds(1));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.request-timeout is required");
    }

    @Test
    void theJwksRefreshIntervalIsAtLeastOneSecond() {
        JwtKeyConfig config = rsaPublic("RS256");
        config.setJwksRefreshMinInterval(Duration.ZERO);
        assertThatThrownBy(() -> registry(config))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("k.jwks-refresh-min-interval must be between PT1S and PT5M, was PT0S");
        config.setJwksRefreshMinInterval(Duration.ofMillis(999));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("must be between PT1S and PT5M");
        config.setJwksRefreshMinInterval(Duration.ofSeconds(1));
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
    }

    private static JwtKeyConfig jwks(String algorithms) {
        JwtKeyConfig config = config(algorithms);
        config.setJwksUrl("https://partner.example/jwks.json");
        return config;
    }

    @Test
    void aJwksKeyThatVerifiesNeedsIssuerAndAudience() {
        JwtKeyConfig config = jwks("ES256");
        assertThatThrownBy(() -> registry(config))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("operaton.extensions.connector.jwt.keys.k.issuer is required with jwks-url")
                .hasMessageContaining("k.allow-any-issuer=true");
        config.setIssuer("https://partner.example");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("operaton.extensions.connector.jwt.keys.k.audience is required with jwks-url")
                .hasMessageContaining("k.allow-any-audience=true");
        config.setAudience(List.of(" ", ""));
        assertThatThrownBy(() -> registry(config))
                .as("blank entries are no audience")
                .hasMessageContaining("k.audience is required with jwks-url");
        config.setAudience(List.of("operaton"));
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
    }

    @Test
    void theOptOutsAreExplicitAndEachCoversOnlyItsOwnCheck() {
        JwtKeyConfig config = jwks("ES256");
        config.setAllowAnyIssuer(true);
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.audience is required with jwks-url");
        config.setAllowAnyAudience(true);
        assertThatCode(() -> registry(config)).doesNotThrowAnyException();
        config.setIssuer("https://partner.example");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("k.allow-any-issuer is set together with")
                .hasMessageContaining("k.issuer");
        config.setAllowAnyIssuer(false);
        config.setAudience(List.of("operaton"));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("k.allow-any-audience is set together with");
    }

    @Test
    void issuerAndAudienceAreOnlyRequiredWhereATokenIsVerifiedWithAJwkSet() {
        JwtKeyConfig encryptOnly = jwks("RSA-OAEP-256");
        encryptOnly.setEncryptionMethods(List.of("A256GCM"));
        assertThatCode(() -> registry(encryptOnly)).as("encryption only").doesNotThrowAnyException();
        assertThatCode(() -> registry(rsaPublic("RS256")))
                .as("a static key is not forced (the README recommends it)")
                .doesNotThrowAnyException();
    }

    // a self-signed P-256 certificate (CN=jwt-test), valid 2025-12-31T23:00:00Z to 2026-12-31T23:00:00Z
    private static final String CERTIFICATE = """
            -----BEGIN CERTIFICATE-----
            MIIBOzCB46ADAgECAggnrZmQeM/T9jAKBggqhkjOPQQDAzATMREwDwYDVQQDEwhq
            d3QtdGVzdDAeFw0yNTEyMzEyMzAwMDBaFw0yNjEyMzEyMzAwMDBaMBMxETAPBgNV
            BAMTCGp3dC10ZXN0MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEBfIvWk34DIsJ
            j0q2fX9KgTZbamHgbH2B4GX5SJKEh9zR8CGQtGy+xZzlB9TDycr92eMhi8U/hdeO
            rR63U+W8KqMhMB8wHQYDVR0OBBYEFIH5H2T34u2uhBNSc2BsZIadbR4EMAoGCCqG
            SM49BAMDA0cAMEQCIBX6cTjrb8m7OlBRS7926f7tw86/YQXxL+MUDKf+37VXAiAw
            1AScwQshCK+r3t3y7yNhR+51g5/CDoTCKq3xWq9NUg==
            -----END CERTIFICATE-----
            """;

    private static JwtKeyRegistry registryAt(String instant, JwtKeyConfig config) {
        return new JwtKeyRegistry(Map.of("k", config), null, 2000, new MutableClock(Instant.parse(instant)));
    }

    @Test
    void aCertificateIsCheckedForItsValidityDatesAtStartup() {
        JwtKeyConfig config = config("ES256");
        config.setPem(CERTIFICATE);
        assertThatCode(() -> registryAt("2026-06-01T12:00:00Z", config)).doesNotThrowAnyException();
        assertThatCode(() -> registryAt("2025-12-31T23:00:00Z", config))
                .as("notBefore itself is valid")
                .doesNotThrowAnyException();
        assertThatCode(() -> registryAt("2026-12-31T23:00:00Z", config))
                .as("notAfter itself is valid")
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> registryAt("2026-12-31T23:00:01Z", config))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("JWT key 'k': pem CERTIFICATE expired on 2026-12-31T23:00:00Z")
                .hasMessageNotContaining("MIIB");
        assertThatThrownBy(() -> registryAt("2025-12-31T22:59:59Z", config))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("pem CERTIFICATE is not valid before 2025-12-31T23:00:00Z");
    }

    @Test
    void aBarePublicKeyHasNoValidityDates() {
        assertThatCode(() -> registryAt("2099-01-01T00:00:00Z", rsaPublic("RS256")))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void theStringVariableLimitIsBounded(int limit) {
        assertThatThrownBy(() -> new JwtKeyRegistry(Map.of(), null, limit))
                .hasMessageContaining("string-variable-limit must be between 1 and 4000");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2000, 4000})
    void theStringVariableLimitBoundariesAreLegal(int limit) {
        assertThat(new JwtKeyRegistry(Map.of(), null, limit).stringVariableLimit())
                .isEqualTo(limit);
    }

    @Test
    void theDefaultKeyMustBeConfigured() {
        assertThatThrownBy(() -> new JwtKeyRegistry(Map.of("k", rsaPublic("RS256")), "other", 2000))
                .hasMessageContaining("The default JWT key (operaton.extensions.connector.jwt.default-key) is not"
                        + " configured; configured: [k]");
    }

    @Test
    void keyNamesAreRestricted() {
        assertThatThrownBy(() -> new JwtKeyRegistry(Map.of("bad name", rsaPublic("RS256")), null, 2000))
                .hasMessageContaining("A JWT key name must match");
    }

    @Test
    void pemProblemsAreNamedWithoutQuotingTheKey() {
        JwtKeyConfig config = config("RS256");
        config.setPem("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("pem block RSA PRIVATE KEY is not supported; convert it to PKCS#8");
        config.setPem("garbage " + pem(RSA.getPublic()));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("pem has text outside of the PEM blocks");
        config.setPem("no pem at all");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("pem has no PEM block")
                .hasMessageNotContaining("no pem at all");
        config.setPem("-----BEGIN ENCRYPTED PRIVATE KEY-----\nAAAA\n-----END ENCRYPTED PRIVATE KEY-----");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("encrypted private key, which is not supported");
        config.setPem(pem(RSA.getPublic()) + pem(RSA_OTHER.getPublic()));
        assertThatThrownBy(() -> registry(config)).hasMessageContaining("more than one public key");
    }

    @Test
    void aPemOnOneLineIsAccepted() {
        // the form an environment file holds: openssl genpkey ... | tr '\n' ' '
        JwtKeyConfig config = config("ES256");
        config.setPem(pem(EC_P256.getPrivate()).replace('\n', ' '));
        assertThat(registry(config).names()).containsExactly("k");
    }

    @Test
    void aMismatchedKeyPairIsRefused() {
        JwtKeyConfig config = config("RS256");
        config.setPem(pem(RSA.getPrivate()) + pem(RSA_OTHER.getPublic()));
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("the private key and the public key do not belong together");
        JwtKeyConfig mixed = config("ES256");
        mixed.setPem(pem(EC_P256.getPrivate()) + pem(RSA.getPublic()));
        assertThatThrownBy(() -> registry(mixed)).hasMessageContaining("are of different types");
    }

    @Test
    void anInvalidJwkIsNamedWithoutQuotingIt() {
        JwtKeyConfig config = config("RS256");
        config.setJwk("{\"kty\":\"RSA\",\"n\":\"s3cr3t-looking\"}");
        assertThatThrownBy(() -> registry(config))
                .hasMessageContaining("jwk is not a valid JSON Web Key")
                .hasMessageNotContaining("s3cr3t");
    }

    @Test
    void toStringNeverShowsKeyMaterial() {
        JwtKeyConfig config = config("HS256");
        config.setSecret(TestKeys.SECRET);
        assertThat(config.toString()).contains("secret=***").doesNotContain(TestKeys.SECRET);
        JwtKeyConfig pemConfig = rsaPublic("RS256");
        assertThat(pemConfig.toString()).contains("pem=***").doesNotContain("BEGIN");
        JwtKeyConfig jwks = config("RS256");
        jwks.setJwksUrl("https://partner.example/jwks?sig=s3cr3t");
        assertThat(jwks.toString()).contains("jwks-url=***").doesNotContain("s3cr3t");
    }

    @Test
    void theRegistryValidatesASnapshot() {
        JwtKeyConfig config = rsaPublic("RS256");
        JwtKeyRegistry registry = registry(config);
        config.setAlgorithms(List.of("none"));
        assertThat(registry.names()).containsExactly("k");
    }
}
