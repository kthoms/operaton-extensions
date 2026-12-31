/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.spin.json.SpinJsonNode;

/** The five connectors in service tasks of a real engine, with the error boundary for rejected tokens. */
class EngineConnectorTest extends AbstractEngineTest {

    @BeforeEach
    void deployModels() {
        deploy("jwt-connector");
    }

    @Test
    void signIssuesATokenTheKeysPublicKeyVerifies() throws Exception {
        Instant before = Instant.now();
        ProcessInstance instance = start("jwt-sign", Map.of("orderId", "order-42", "amount", 120));
        String token = (String) historic(instance, "outboundToken");
        SignedJWT jwt = SignedJWT.parse(token);
        assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) TestKeys.RSA.getPublic())))
                .isTrue();
        assertThat(jwt.getHeader().getKeyID()).isEqualTo("rsa-1");
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo("order-42");
        assertThat(jwt.getJWTClaimsSet().getLongClaim("amount")).isEqualTo(120L);
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo("https://issuer.example");
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("partner");
        assertThat(jwt.getJWTClaimsSet().getJWTID()).isEqualTo(historic(instance, "outboundJti"));
        long expiresAt = (Long) historic(instance, "outboundExpiresAt");
        assertThat(expiresAt)
                .isBetween(
                        before.plus(Duration.ofMinutes(10)).getEpochSecond(),
                        Instant.now().plus(Duration.ofMinutes(10)).getEpochSecond());
        assertThat(endedActivities(instance)).contains("end-jwt-sign");
    }

    @Test
    void aValidPartnerTokenIsVerifiedAgainstTheJwks() {
        String token = partnerToken(
                Map.of("sub", "callback-7", "amount", 99), Instant.now().plusSeconds(300));
        ProcessInstance instance = start("jwt-verify", Map.of("callbackToken", token));
        assertThat(historic(instance, "verified")).isEqualTo(true);
        assertThat(historic(instance, "partnerSubject")).isEqualTo("callback-7");
        assertThat(historic(instance, "partnerAmount")).isEqualTo(99L);
        SpinJsonNode claims = (SpinJsonNode) historic(instance, "partnerClaims");
        assertThat(claims.prop("iss").stringValue()).isEqualTo("https://partner.example");
        assertThat(endedActivities(instance)).contains("end-jwt-verify").doesNotContain("rejected-jwt-verify");
    }

    @Test
    void anExpiredTokenTakesTheErrorBoundary() {
        String token = partnerToken(Map.of("sub", "callback-7"), Instant.now().minusSeconds(120));
        ProcessInstance instance = start("jwt-verify", Map.of("callbackToken", token));
        assertThat(endedActivities(instance)).contains("rejected-jwt-verify").doesNotContain("end-jwt-verify");
        assertThat(historic(instance, "errorCode")).isEqualTo("JWT_INVALID");
        assertThat((String) historic(instance, "errorMessage"))
                .startsWith("expired: ")
                .doesNotContain(token);
        assertThat(historic(instance, "verified")).isNull();
    }

    @Test
    void aTokenSignedByAnotherKeyOrWithoutARequiredClaimTakesTheErrorBoundary() throws Exception {
        // the right algorithm and kid, but signed by a key that is not the partner's
        SignedJWT foreign = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("partner-1").build(),
                new JWTClaimsSet.Builder()
                        .issuer("https://partner.example")
                        .audience("operaton")
                        .subject("x")
                        .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                        .build());
        foreign.sign(new ECDSASigner((ECPrivateKey) TestKeys.generateEc().getPrivate()));
        ProcessInstance instance = start("jwt-verify", Map.of("callbackToken", foreign.serialize()));
        assertThat((String) historic(instance, "errorMessage"))
                .isEqualTo("bad-signature: the signature does not verify with key 'partner'");
        String noRequiredSub = partnerToken(Map.of(), Instant.now().plusSeconds(300));
        ProcessInstance missing = start("jwt-verify", Map.of("callbackToken", noRequiredSub));
        assertThat((String) historic(missing, "errorMessage"))
                .isEqualTo("missing-claim: the required claim 'sub' is absent");
    }

    @Test
    void aSignedTokenIsSealedAndOpenedAgain() {
        String inner = partnerToken(Map.of("sub", "s"), Instant.now().plusSeconds(300));
        ProcessInstance sealed = start("jwt-encrypt", Map.of("innerToken", inner));
        String token = (String) historic(sealed, "sealedToken");
        assertThat(token.split("\\.")).hasSize(5);
        assertThat(historic(sealed, "sealedKeyId")).isEqualTo("enc-1");
        ProcessInstance opened = start("jwt-decrypt", Map.of("sealedToken", token));
        assertThat(historic(opened, "innerToken")).isEqualTo(inner);
        assertThat(historic(opened, "wasNested")).isEqualTo(true);
    }

    @Test
    void decodeShowsTheClaimsAndSaysTheyAreUnverified() {
        String token = partnerToken(Map.of("sub", "peek"), Instant.now().minusSeconds(3600));
        ProcessInstance instance = start("jwt-decode", Map.of("anyToken", token));
        assertThat(historic(instance, "peekSubject")).isEqualTo("peek");
        assertThat(historic(instance, "peekVerified")).isEqualTo(false);
        assertThat(historic(instance, "peekAlgorithm")).isEqualTo("ES256");
    }

    @Test
    void decodeResultsAreOnlyAvailableUnderTheUnverifiedPrefix() {
        // the names of a verify ("subject") do not exist for a decode: an unverified value cannot be
        // mistaken for a verified one by name
        String token = partnerToken(Map.of("sub", "peek"), Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> start("jwt-decode-plain-name", Map.of("anyToken", token)))
                .hasMessageContaining("Cannot resolve identifier 'subject'");
    }

    @Test
    void aCallWithoutTheTokenFailsAsAnIncidentNotAsABpmnError() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("callbackToken", null);
        assertThatThrownBy(() -> start("jwt-verify", variables))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessage("jwt-verify: parameter 'jwt' is required");
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("jwt-verify")
                        .list())
                .as("the failed start is rolled back")
                .isEmpty();
    }
}
