/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Signature;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The JWT bearer assertion: RS256 over the documented claims, verifiable with the uploaded certificate's key. */
class JwtSignerTest {

    @Test
    void signsTheDocumentedClaimsWithRs256() throws Exception {
        SalesforceOrgConfig config = Fixture.jwtBearer("https://login.salesforce.com");
        JwtSigner signer = JwtSigner.of("crm", config);

        String jwt = signer.assertion(1_767_268_800L);

        String[] parts = jwt.split("\\.");
        assertThat(parts).hasSize(3);
        assertThat(Json.readObject(decode(parts[0]))).isEqualTo(Map.of("alg", "RS256"));
        assertThat(Json.readObject(decode(parts[1])))
                .containsEntry("iss", Fixture.CLIENT_ID)
                .containsEntry("sub", Fixture.USERNAME)
                .containsEntry("aud", "https://login.salesforce.com")
                .containsEntry("exp", 1_767_268_800L + JwtSigner.ASSERTION_LIFETIME_SECONDS);
        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(Fixture.KEY_PAIR.getPublic());
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
        assertThat(signer.toString()).doesNotContain("PRIVATE");
    }

    @Test
    void theAudienceCanBeOverridden(@TempDir Path dir) throws Exception {
        Path key = dir.resolve("server.key");
        Files.writeString(key, Fixture.privatePem());
        SalesforceOrgConfig config = Fixture.jwtBearer("https://acme.my.salesforce.com");
        config.setPrivateKey(null);
        config.setPrivateKeyPath(key.toString());
        config.setAudience("https://test.salesforce.com/");

        String jwt = JwtSigner.of("crm", config).assertion(0);

        assertThat(Json.readObject(decode(jwt.split("\\.")[1]))).containsEntry("aud", "https://test.salesforce.com");
    }

    @Test
    void refusesPkcs1AndGarbageWithoutEchoingTheKey() {
        SalesforceOrgConfig pkcs1 = Fixture.jwtBearer("https://login.salesforce.com");
        pkcs1.setPrivateKey("-----BEGIN RSA PRIVATE KEY-----\nTOPSECRETBYTES\n-----END RSA PRIVATE KEY-----");
        assertThatThrownBy(() -> JwtSigner.of("crm", pkcs1))
                .hasMessageContaining("PKCS#1")
                .hasMessageNotContaining("TOPSECRET");

        SalesforceOrgConfig broken = Fixture.jwtBearer("https://login.salesforce.com");
        broken.setPrivateKey("-----BEGIN PRIVATE KEY-----\nTOPSECRETBYTES\n-----END PRIVATE KEY-----");
        assertThatThrownBy(() -> JwtSigner.of("crm", broken))
                .hasMessageContaining("not a valid RSA private key")
                .hasMessageNotContaining("TOPSECRET")
                .hasNoCause();

        SalesforceOrgConfig missing = Fixture.jwtBearer("https://login.salesforce.com");
        missing.setPrivateKey(null);
        missing.setPrivateKeyPath("/does/not/exist.key");
        assertThatThrownBy(() -> JwtSigner.of("crm", missing)).hasMessageContaining("does not exist");
    }

    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }
}
