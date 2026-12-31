/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.example;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.Incident;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the partner callback end to end against PostgreSQL, with a WireMock container as the fake
 * partner that serves exactly the shipped mappings of {@code example/wiremock/mappings} (its JWK set
 * and its confirmation endpoint) and the shipped demo tokens of {@code example/demo-tokens}, the same
 * ones the README walkthrough uses. Only the application's own signing key is generated here.
 */
@SpringBootTest
@Testcontainers
class PartnerCallbackIT {

    /** The application's signing key, generated for this run: nothing of it is stored. */
    static final KeyPair OUTBOUND = outboundKey();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            // the data directory in memory: no anonymous Docker volume is left behind by every test run
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> partner = new GenericContainer<>("wiremock/wiremock:3.13.2")
            .withExposedPorts(8080)
            .withFileSystemBind(
                    Path.of("wiremock/mappings").toAbsolutePath().toString(),
                    "/home/wiremock/mappings",
                    BindMode.READ_ONLY)
            .waitingFor(Wait.forHttp("/__admin/health").forStatusCode(200));

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        String partnerUrl = "http://" + partner.getHost() + ":" + partner.getMappedPort(8080);
        String prefix = "operaton.extensions.connector.jwt.keys.";
        registry.add(prefix + "partner.jwks-url", () -> partnerUrl + "/.well-known/jwks.json");
        registry.add(prefix + "partner.allow-insecure-http", () -> "true");
        registry.add(prefix + "outbound.pem", PartnerCallbackIT::outboundPem);
        registry.add("partner.confirmation-url", () -> partnerUrl + "/confirmations");
    }

    @Autowired
    CallbackService callbacks;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    WireMock partnerAdmin;

    @BeforeEach
    void resetRequests() {
        partnerAdmin = new WireMock(partner.getHost(), partner.getMappedPort(8080));
        partnerAdmin.resetRequests();
    }

    @Test
    void aPaidCallbackIsVerifiedAndConfirmedWithASignedToken() throws Exception {
        String id = callbacks.receive(demoToken("paid"));
        awaitEnd(id);

        assertThat(endedActivities(id))
                .contains("verifyCallback", "issueConfirmation", "sendConfirmation", "callbackConfirmed")
                .doesNotContain("callbackRejected");
        assertThat(variable(id, "orderId")).isEqualTo("order-1001");
        assertThat(variable(id, "paymentStatus")).isEqualTo("paid");
        assertThat(variable(id, "amount")).isEqualTo(149.9);
        assertThat(variable(id, "callbackId")).isEqualTo("cb-order-1001");

        List<LoggedRequest> sent = partnerAdmin.find(postRequestedFor(urlEqualTo("/confirmations"))
                .withRequestBody(matchingJsonPath("$.orderId", equalTo("order-1001"))));
        assertThat(sent).hasSize(1);
        String authorization = sent.get(0).getHeader("Authorization");
        assertThat(authorization).startsWith("Bearer ");
        SignedJWT confirmation = SignedJWT.parse(authorization.substring("Bearer ".length()));
        assertThat(confirmation.verify(new ECDSAVerifier((ECPublicKey) OUTBOUND.getPublic())))
                .isTrue();
        assertThat(confirmation.getHeader().getKeyID()).isEqualTo("shop-2026");
        assertThat(confirmation.getJWTClaimsSet().getSubject()).isEqualTo("order-1001");
        assertThat(confirmation.getJWTClaimsSet().getIssuer()).isEqualTo("https://shop.example");
        assertThat(confirmation.getJWTClaimsSet().getAudience()).containsExactly("partner");
        assertThat(confirmation.getJWTClaimsSet().getStringClaim("callbackId")).isEqualTo("cb-order-1001");
        assertThat(confirmation.getJWTClaimsSet().getJWTID()).isEqualTo(variable(id, "confirmationId"));
        assertThat(Duration.between(
                        confirmation.getJWTClaimsSet().getIssueTime().toInstant(),
                        confirmation.getJWTClaimsSet().getExpirationTime().toInstant()))
                .isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void anExpiredCallbackIsRejectedAndNothingIsSent() throws Exception {
        String id = callbacks.receive(demoToken("expired"));
        awaitEnd(id);

        assertThat(endedActivities(id)).contains("callbackRejected").doesNotContain("issueConfirmation");
        assertThat(variable(id, "rejectionCode")).isEqualTo("JWT_INVALID");
        assertThat((String) variable(id, "rejectionReason")).startsWith("expired: ");
        assertThat(variable(id, "orderId")).isNull();
        assertThat(partnerAdmin.find(postRequestedFor(urlEqualTo("/confirmations"))))
                .isEmpty();
    }

    @Test
    void aTamperedCallbackIsRejected() throws Exception {
        String id = callbacks.receive(demoToken("tampered"));
        awaitEnd(id);

        assertThat(endedActivities(id)).contains("callbackRejected");
        assertThat((String) variable(id, "rejectionReason"))
                .isEqualTo("bad-signature: the signature does not verify with key 'partner'");
        assertThat(partnerAdmin.find(postRequestedFor(urlEqualTo("/confirmations"))))
                .isEmpty();
    }

    @Test
    void aConfirmationThePartnerRefusesEndsAsAnIncident() throws Exception {
        String id = callbacks.receive(demoToken("refused"));

        Incident incident = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .singleResult(),
                        found -> found != null);
        assertThat(incident.getActivityId()).isEqualTo("sendConfirmation");
        assertThat(incident.getIncidentMessage())
                .isEqualTo("The partner refused the confirmation of order order-1003: HTTP 409")
                .doesNotContain("Bearer");
        assertThat(partnerAdmin.find(postRequestedFor(urlEqualTo("/confirmations"))))
                .as("failedJobRetryTimeCycle R2/PT1S: two attempts in all, then the incident")
                .hasSize(2);
    }

    // ---------------------------------------------------------------- helpers

    static String demoToken(String name) throws IOException {
        return Files.readString(Path.of("demo-tokens", name + ".jwt"), StandardCharsets.US_ASCII)
                .trim();
    }

    void awaitEnd(String id) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(id)
                                .finished()
                                .count()
                        == 1);
    }

    List<String> endedActivities(String id) {
        return historyService.createHistoricActivityInstanceQuery().processInstanceId(id).finished().list().stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    Object variable(String id, String name) {
        var value = historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(id)
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static KeyPair outboundKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The private key as one line of PKCS#8 PEM, as the README's {@code example/.env} holds it. */
    private static String outboundPem() {
        return "-----BEGIN PRIVATE KEY----- "
                + Base64.getEncoder().encodeToString(OUTBOUND.getPrivate().getEncoded())
                + " -----END PRIVATE KEY-----";
    }
}
