/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.type.ValueType;

/** The five delegates in a real engine: result variables, the error boundary and the refused local names. */
class EngineDelegateTest extends AbstractEngineTest {

    @BeforeEach
    void deployModels() {
        deploy("jwt-delegate");
    }

    @Test
    void signStoresTheResultUnderTheGivenPrefix() throws Exception {
        ProcessInstance instance = start("jwt-delegate-sign", Map.of("claimsText", "{\"sub\":\"order-42\"}"));
        String token = (String) historic(instance, "outboundToken");
        SignedJWT jwt = SignedJWT.parse(token);
        assertThat(jwt.verify(new MACVerifier(TestKeys.SECRET.getBytes(StandardCharsets.UTF_8))))
                .isTrue();
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo("order-42");
        assertThat(historic(instance, "outboundAlgorithm")).isEqualTo("HS256");
        assertThat(historic(instance, "outboundJwtId"))
                .isEqualTo(jwt.getJWTClaimsSet().getJWTID());
        assertThat(historic(instance, "resultPrefix"))
                .as("the input stays a local of the task")
                .isEqualTo("outbound");
    }

    @Test
    void verifyStoresTheClaimsAsJsonTextAndNotAsAMap() {
        String token = (String)
                historic(start("jwt-delegate-sign", Map.of("claimsText", "{\"sub\":\"s\",\"n\":1}")), "outboundToken");
        ProcessInstance instance = start("jwt-delegate-verify", Map.of("incoming", token));
        assertThat(historic(instance, "jwtVerified")).isEqualTo(true);
        assertThat(historic(instance, "jwtSubject")).isEqualTo("s");
        assertThat((String) historic(instance, "jwtClaimsJson")).contains("\"n\":1");
        assertThat(historic(instance, "jwtClaims")).as("maps are not stored").isNull();
        assertThat(endedActivities(instance)).contains("end-jwt-delegate-verify");
    }

    @Test
    void aRejectedTokenTakesTheErrorBoundaryOfTheDelegate() {
        String tampered = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJtYWxsb3J5In0.c2lnbmF0dXJlLW9mLWFub3RoZXIta2V5LTAxMjM0NTY3";
        ProcessInstance instance = start("jwt-delegate-verify", Map.of("incoming", tampered));
        assertThat(endedActivities(instance)).contains("rejected-jwt-delegate-verify");
        assertThat(historic(instance, "errorCode")).isEqualTo("JWT_INVALID");
        assertThat((String) historic(instance, "errorMessage")).startsWith("bad-signature: ");
    }

    @Test
    void encryptAndDecryptRoundTrip() {
        ProcessInstance sealed = start("jwt-delegate-encrypt", Map.of("claimsText", "{\"sub\":\"sealed\"}"));
        String token = (String) historic(sealed, "jwtToken");
        assertThat(historic(sealed, "jwtEncryptionMethod")).isEqualTo("A256GCM");
        ProcessInstance opened = start("jwt-delegate-decrypt", Map.of("jwtToken", token));
        assertThat(historic(opened, "jwtSubject")).isEqualTo("sealed");
        assertThat(historic(opened, "jwtNested")).isEqualTo(false);
    }

    @Test
    void decodeFlagsTheResultAsUnverified() {
        String token =
                partnerToken(Map.of("sub", "peek"), java.time.Instant.now().plusSeconds(60));
        ProcessInstance instance = start("jwt-delegate-decode", Map.of("incoming", token));
        // own prefix: nothing of an unverified token is stored under the names a verify writes
        assertThat(historic(instance, "jwtUnverifiedVerified")).isEqualTo(false);
        assertThat(historic(instance, "jwtUnverifiedSubject")).isEqualTo("peek");
        assertThat(historic(instance, "jwtUnverifiedKeyId")).isEqualTo("partner-1");
        assertThat(historic(instance, "jwtVerified")).isNull();
        assertThat(historic(instance, "jwtSubject")).isNull();
        assertThat(historic(instance, "jwtClaimsJson")).isNull();
        assertThat(historic(instance, "jwtUnverifiedClaimsJson")).isNotNull();
    }

    @Test
    void aTokenLocalVariableIsRefusedWithoutItsValue() {
        assertThatThrownBy(() -> start("jwt-delegate-token-local", Map.of("incoming", "x.y.z")))
                .isInstanceOf(JwtConnectorException.class)
                .hasMessageContaining("'token'")
                .hasMessageNotContaining("s3cr3t-local-value");
    }

    @Test
    void aLongTokenIsStoredAsJsonAndReadsBackAsTheSameText() {
        // a claim large enough to push the token past the 2000-character limit
        String claims = "{\"sub\":\"s\",\"blob\":\"" + "x".repeat(2500) + "\"}";
        ProcessInstance instance = start("jwt-delegate-sign", Map.of("claimsText", claims));
        assertThat(historicInstance(instance, "outboundToken").getTypeName()).isEqualTo(ValueType.OBJECT.getName());
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("outboundToken")
                        .singleResult()
                        .getValue())
                .isInstanceOf(String.class);
    }
}
