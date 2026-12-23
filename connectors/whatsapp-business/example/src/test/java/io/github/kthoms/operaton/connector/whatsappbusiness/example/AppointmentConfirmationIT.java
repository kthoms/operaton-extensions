/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.Task;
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
 * The appointment confirmation end to end against PostgreSQL: WireMock plays the Graph API, and the test plays Meta's
 * signed webhook deliveries against the application's real HTTP endpoint. All credentials are throwaway test values.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class AppointmentConfirmationIT {

    static final String PHONE_NUMBER_ID = "106540352242922";
    static final String SEND = "/v21.0/" + PHONE_NUMBER_ID + "/messages";
    static final String APP_SECRET = "it-app-secret";
    static final String VERIFY_TOKEN = "it-verify-token";
    static final String MOBILE = "4915112345678";
    static final String WEBHOOK = "/operaton-whatsapp-business/webhook";
    static final WireMockServer GRAPH = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        GRAPH.start();
        Runtime.getRuntime().addShutdownHook(new Thread(GRAPH::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void whatsappProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.whatsapp-business.";
        registry.add(prefix + "base-url", () -> "http://localhost:" + GRAPH.port());
        registry.add(prefix + "access-token", () -> "it-access-token");
        registry.add(prefix + "phone-number-id", () -> PHONE_NUMBER_ID);
        registry.add(prefix + "app-secret", () -> APP_SECRET);
        registry.add(prefix + "webhook-verify-token", () -> VERIFY_TOKEN);
        registry.add(prefix + "webhook.enabled", () -> "true");
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    AppointmentConfirmations confirmations;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void graphAcceptsMessages() {
        GRAPH.resetAll();
        GRAPH.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"messaging_product\":\"whatsapp\",\"contacts\":[{\"input\":\"" + MOBILE
                                + "\",\"wa_id\":\"" + MOBILE + "\"}],\"messages\":[{\"id\":\"wamid.IT0001\","
                                + "\"message_status\":\"accepted\"}]}")));
    }

    @Test
    void confirmButtonSendsTheConfirmationAndEndsTheProcess() throws Exception {
        ProcessInstance instance = confirmations.ask("A-1001", "Maria", "+4915112345678", "Tue 9 Dec, 09:00");

        // the template with its parameters and both quick-reply buttons
        GRAPH.verify(postRequestedFor(urlEqualTo(SEND)).withRequestBody(equalToJson("""
                        {"messaging_product":"whatsapp","to":"4915112345678","type":"template",
                         "template":{"name":"appointment_reminder","language":{"code":"en_US"},"components":[
                           {"type":"body","parameters":[{"type":"text","text":"Maria"},{"type":"text","text":"Tue 9 Dec, 09:00"}]},
                           {"type":"button","sub_type":"quick_reply","index":"0","parameters":[{"type":"payload","payload":"confirm"}]},
                           {"type":"button","sub_type":"quick_reply","index":"1","parameters":[{"type":"payload","payload":"cancel"}]}]}}
                        """, true, true)));
        assertThat(runtimeService.getVariable(instance.getId(), "whatsappMessageId"))
                .isEqualTo("wamid.IT0001");
        assertThat(runtimeService.getVariable(instance.getId(), "whatsappContact"))
                .isEqualTo(MOBILE);

        assertThat(deliver(
                                buttonReply("wamid.IN0001", "confirm", "Confirm"),
                                signed(buttonReply("wamid.IN0001", "confirm", "Confirm")))
                        .statusCode())
                .isEqualTo(200);

        await().atMost(Duration.ofSeconds(10)).until(() -> !isRunning(instance));
        GRAPH.verify(postRequestedFor(urlEqualTo(SEND))
                .withRequestBody(equalToJson(
                        "{\"type\":\"text\",\"to\":\"" + MOBILE + "\",\"text\":{\"body\":\"Thank you, Maria. Your"
                                + " appointment on Tue 9 Dec, 09:00 is confirmed.\"}}",
                        true,
                        true)));
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("AppointmentConfirmed")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void cancelButtonAsksTheFrontDeskToCall() throws Exception {
        ProcessInstance instance = confirmations.ask("A-1002", "Jonas", "+4915112345678", "Wed 10 Dec, 14:30");
        String body = buttonReply("wamid.IN0002", "cancel", "Cancel");

        assertThat(deliver(body, signed(body)).statusCode()).isEqualTo(200);

        // the step after the reply runs in a job of its own (asyncBefore), not inside Meta's webhook request
        await().atMost(Duration.ofSeconds(10))
                .until(() -> taskService
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .taskCandidateUser("alice")
                                .count()
                        == 1);
        Task call = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskCandidateUser("alice")
                .singleResult();
        assertThat(call.getName()).isEqualTo("Call patient");
        assertThat(runtimeService.getVariable(instance.getId(), "whatsappReplyPayload"))
                .isEqualTo("cancel");
        taskService.complete(call.getId());
        assertThat(isRunning(instance)).isFalse();
    }

    @Test
    void aForgedDeliveryIsRefusedAndTheProcessKeepsWaiting() throws Exception {
        ProcessInstance instance = confirmations.ask("A-1003", "Kim", "+4915112345678", "Thu 11 Dec, 11:00");
        String body = buttonReply("wamid.IN0003", "confirm", "Confirm");

        assertThat(deliver(body, "sha256=" + "0".repeat(64)).statusCode()).isEqualTo(401);
        assertThat(deliver(body, null).statusCode()).isEqualTo(401);

        assertThat(isRunning(instance)).isTrue();
        assertThat(runtimeService.getActiveActivityIds(instance.getId())).containsExactly("AwaitAnswer");
    }

    @Test
    void metVerifiesTheWebhookWithTheHandshake() throws Exception {
        HttpResponse<String> ok = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + WEBHOOK
                                + "?hub.mode=subscribe&hub.verify_token=" + VERIFY_TOKEN + "&hub.challenge=1158201444"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(ok.statusCode()).isEqualTo(200);
        assertThat(ok.body()).isEqualTo("1158201444");

        HttpResponse<String> wrong = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + WEBHOOK
                                + "?hub.mode=subscribe&hub.verify_token=nope&hub.challenge=1158201444"))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(wrong.statusCode()).isEqualTo(403);
    }

    @Test
    void aRecipientTheApiRefusesFailsTheStartWithTheErrorKind() {
        GRAPH.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":{\"message\":\"Recipient phone number not in allowed list\","
                                + "\"type\":\"OAuthException\",\"code\":131030,\"fbtrace_id\":\"AbC123\"}}")));

        assertThatThrownBy(() -> confirmations.ask("A-1004", "Lee", "+4915100000000", "Fri 12 Dec, 08:00"))
                .hasStackTraceContaining("RECIPIENT")
                .hasStackTraceContaining("Recipient phone number not in allowed list");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("A-1004")
                        .count())
                .isZero();
    }

    private boolean isRunning(ProcessInstance instance) {
        return runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count()
                > 0;
    }

    private static String buttonReply(String id, String payload, String text) {
        return "{\"object\":\"whatsapp_business_account\",\"entry\":[{\"id\":\"102290129340398\",\"changes\":[{\"field\":"
                + "\"messages\",\"value\":{\"messaging_product\":\"whatsapp\",\"metadata\":{\"phone_number_id\":\""
                + PHONE_NUMBER_ID + "\"},\"messages\":[{\"from\":\"" + MOBILE + "\",\"id\":\"" + id
                + "\",\"timestamp\":\"" + (System.currentTimeMillis() / 1000) + "\",\"type\":\"button\",\"button\":"
                + "{\"payload\":\"" + payload + "\",\"text\":\"" + text + "\"}}]}}]}]}";
    }

    /** Signs a delivery as Meta does: HMAC-SHA256 of the raw body with the app secret. */
    private static String signed(String body) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(APP_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private HttpResponse<String> deliver(String body, String signature) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + WEBHOOK))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (signature != null) {
            request.header("X-Hub-Signature-256", signature);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
