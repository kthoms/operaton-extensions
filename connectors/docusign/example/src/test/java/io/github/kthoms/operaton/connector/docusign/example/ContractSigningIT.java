/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the contract signing process end to end: PostgreSQL for the engine, the job executor running the
 * asynchronous "Send contract" task, DocuSign's REST API and OAuth server played by WireMock (DocuSign has no local
 * server, and the demo needs an account), and DocuSign Connect delivering signed JSON events over HTTP to the real
 * endpoint of the starter.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ContractSigningIT {

    private static final String ACCOUNT = "11111111-2222-3333-4444-555555555555";
    private static final String TEMPLATE = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final String HMAC_KEY = "it-connect-key";
    private static final WireMockServer DOCUSIGN =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());
    private static final String PRIVATE_KEY = privateKeyPem();

    static {
        DOCUSIGN.start();
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @DynamicPropertySource
    static void docusign(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.docusign.";
        registry.add(prefix + "account-id", () -> ACCOUNT);
        registry.add(prefix + "integration-key", () -> "it-integration-key");
        registry.add(prefix + "user-id", () -> "it-user");
        registry.add(prefix + "private-key", () -> PRIVATE_KEY);
        registry.add(prefix + "auth-host", () -> "localhost:" + DOCUSIGN.port());
        registry.add(prefix + "allowed-hosts", () -> "localhost");
        registry.add(prefix + "allow-insecure-http", () -> "true");
        registry.add(prefix + "connect.hmac-keys", () -> HMAC_KEY);
    }

    @AfterAll
    static void stopDocusign() throws Exception {
        DOCUSIGN.stop();
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private String envelopeId;
    private byte[] pdf;

    @BeforeEach
    void stubDocusign() throws Exception {
        DOCUSIGN.resetAll();
        envelopeId = UUID.randomUUID().toString();
        pdf = ("%PDF-1.7 signed " + envelopeId).getBytes(StandardCharsets.UTF_8);
        String api = "/restapi/v2.1/accounts/" + ACCOUNT;
        DOCUSIGN.stubFor(post(urlPathEqualTo("/oauth/token"))
                .willReturn(
                        aResponse().withStatus(200).withBody("{\"access_token\":\"it-token\",\"expires_in\":3600}")));
        DOCUSIGN.stubFor(get(urlPathEqualTo("/oauth/userinfo"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"accounts\":[{\"account_id\":\"" + ACCOUNT + "\",\"base_uri\":\"http://localhost:"
                                + DOCUSIGN.port() + "\"}]}")));
        DOCUSIGN.stubFor(get(urlPathEqualTo(api + "/envelopes"))
                .willReturn(aResponse().withStatus(200).withBody("{\"resultSetSize\":\"0\"}")));
        DOCUSIGN.stubFor(post(urlPathEqualTo(api + "/envelopes"))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"envelopeId\":\"" + envelopeId + "\",\"status\":\"sent\"}")));
        DOCUSIGN.stubFor(get(urlPathEqualTo(api + "/envelopes/" + envelopeId + "/documents/combined"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/pdf")
                        .withBody(pdf)));
    }

    private ProcessInstance sendContract() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "contract-signing",
                Map.of(
                        "templateId", TEMPLATE,
                        "contractTitle", "Service agreement 42",
                        "signerName", "Jane Doe",
                        "signerEmail", "jane@example.test",
                        "amount", "1200.00"));
        await().atMost(Duration.ofSeconds(60))
                .until(() -> envelopeId.equals(runtimeService.getVariable(instance.getId(), "docusignEnvelopeId")));
        return instance;
    }

    private HttpResponse<String> connect(String event, String key) throws IOException, InterruptedException {
        byte[] body = ("{\"event\":\"" + event + "\",\"apiVersion\":\"v2.1\",\"generatedDateTime\":\"" + Instant.now()
                        + "\",\"data\":{\"accountId\":\"" + ACCOUNT + "\",\"envelopeId\":\"" + envelopeId + "\"}}")
                .getBytes(StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/operaton-docusign/connect"))
                .header("Content-Type", "application/json")
                .header("X-DocuSign-Signature-1", sign(key, body))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String sign(String key, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String privateKeyPem() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return "-----BEGIN PRIVATE KEY-----\n"
                    + Base64.getMimeEncoder()
                            .encodeToString(
                                    generator.generateKeyPair().getPrivate().getEncoded())
                    + "\n-----END PRIVATE KEY-----";
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void theSignedContractIsDownloadedAfterTheCompletedEvent() throws Exception {
        ProcessInstance instance = sendContract();

        DOCUSIGN.verify(
                1,
                postRequestedFor(urlPathEqualTo("/restapi/v2.1/accounts/" + ACCOUNT + "/envelopes"))
                        .withRequestBody(equalToJson(
                                "{\"templateId\":\"" + TEMPLATE + "\",\"status\":\"sent\","
                                        + "\"emailSubject\":\"Please sign: Service agreement 42\",\"templateRoles\":[{\"roleName\":\"Customer\","
                                        + "\"name\":\"Jane Doe\",\"email\":\"jane@example.test\",\"tabs\":{\"textTabs\":["
                                        + "{\"tabLabel\":\"contractTitle\",\"value\":\"Service agreement 42\"},"
                                        + "{\"tabLabel\":\"amount\",\"value\":\"1200.00\"}]}}]}",
                                true,
                                true)));
        assertThat(connect("envelope-completed", HMAC_KEY).statusCode()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(60))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count()
                        == 1);
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("endSigned")
                        .count())
                .isEqualTo(1);
        FileValue file = (FileValue) historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName("docusignDocument")
                .singleResult()
                .getTypedValue();
        assertThat(file.getFilename()).isEqualTo(envelopeId + ".pdf");
        try (InputStream in = file.getValue()) {
            assertThat(in.readAllBytes()).isEqualTo(pdf);
        }
    }

    @Test
    void aDeclinedEnvelopeEndsTheContractAsDeclined() throws Exception {
        ProcessInstance instance = sendContract();

        assertThat(connect("envelope-declined", HMAC_KEY).statusCode()).isEqualTo(200);

        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricActivityInstanceQuery()
                                .processInstanceId(instance.getId())
                                .activityId("endDeclined")
                                .finished()
                                .count()
                        == 1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("docusignEnvelopeStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("declined");
    }

    @Test
    void aCallbackWithAWrongSignatureIsRefusedAndTheContractKeepsWaiting() throws Exception {
        ProcessInstance instance = sendContract();

        HttpResponse<String> response = connect("envelope-completed", "not-the-connect-key");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .isEqualTo(1);
        assertThat(runtimeService
                        .createEventSubscriptionQuery()
                        .processInstanceId(instance.getId())
                        .eventType("message")
                        .count())
                .isEqualTo(3);
    }
}
