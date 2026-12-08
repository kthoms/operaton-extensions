/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.Incident;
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
 * The appointment reminder end to end against PostgreSQL: WireMock plays the Twilio Messages API,
 * and the test plays Twilio's signed status callbacks against the application's real HTTP endpoint.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class AppointmentReminderIT {

    static final String ACCOUNT_SID = "AC00000000000000000000000000000000";
    static final String AUTH_TOKEN = "it-auth-token";
    static final String CALLBACK_URL = "https://dental.example.test/operaton-sms/callbacks/twilio";
    static final String MESSAGES = "/2010-04-01/Accounts/" + ACCOUNT_SID + "/Messages.json";
    static final WireMockServer TWILIO = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        TWILIO.start();
        Runtime.getRuntime().addShutdownHook(new Thread(TWILIO::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void twilioProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.sms.providers.twilio.";
        registry.add(prefix + "base-url", () -> "http://localhost:" + TWILIO.port());
        registry.add(prefix + "account-sid", () -> ACCOUNT_SID);
        registry.add(prefix + "auth-token", () -> AUTH_TOKEN);
        registry.add(prefix + "callback-url", () -> CALLBACK_URL);
        // one attempt, so the rejected path reaches its incident at once (the default retries five times a minute
        // apart)
        registry.add("operaton.extensions.connector.sms.job-retry-time-cycle", () -> "R1/PT1S");
    }

    @Value("${local.server.port}")
    int port;

    @Autowired
    AppointmentReminders reminders;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void twilioAcceptsMessages() {
        TWILIO.resetAll();
        TWILIO.stubFor(post(urlEqualTo(MESSAGES))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"SM0123456789abcdef0123456789abcdef\",\"status\":\"queued\"}")));
    }

    @Test
    void deliveredReminderEndsTheProcess() throws Exception {
        ProcessInstance instance = reminders.remind("A-1001", "Maria", "+4915112345678", "Tue 9 Dec, 09:00");

        Map<String, String> sent = awaitSentMessage("+4915112345678");
        assertThat(sent.get("Body"))
                .isEqualTo("Hello Maria, this is Acme Dental: your appointment is on"
                        + " Tue 9 Dec, 09:00. Please call us if you cannot come.");
        assertThat(sent.get("From")).isEqualTo("+15005550006");

        assertThat(callback(sent.get("StatusCallback"), "sent", null).statusCode())
                .isEqualTo(200);
        assertThat(isRunning(instance)).isTrue();
        assertThat(callback(sent.get("StatusCallback"), "delivered", null).statusCode())
                .isEqualTo(200);

        assertThat(isRunning(instance)).isFalse();
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("ReminderDelivered")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void undeliveredReminderAsksTheFrontDeskToCall() throws Exception {
        ProcessInstance instance = reminders.remind("A-1002", "Jonas", "+4917098765432", "Wed 10 Dec, 14:30");
        Map<String, String> sent = awaitSentMessage("+4917098765432");

        HttpResponse<String> forged = postCallback(sent.get("StatusCallback"), "delivered", null, "forged-signature");
        assertThat(forged.statusCode()).isEqualTo(403);
        assertThat(callback(sent.get("StatusCallback"), "undelivered", "30003").statusCode())
                .isEqualTo(200);

        Task call = taskService
                .createTaskQuery()
                .processInstanceId(instance.getId())
                .taskCandidateUser("alice")
                .singleResult();
        assertThat(call.getName()).isEqualTo("Call patient");
        assertThat(runtimeService.getVariable(instance.getId(), "smsErrorCode")).isEqualTo("30003");
        assertThat(runtimeService.getVariable(instance.getId(), "smsDeliveryStatus"))
                .isEqualTo("FAILED");
        taskService.complete(call.getId());
        assertThat(isRunning(instance)).isFalse();
    }

    @Test
    void rejectedSendBecomesAnIncident() {
        TWILIO.stubFor(post(urlEqualTo(MESSAGES))
                .withRequestBody(containing("To=%2B15005550001"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":21211,\"message\":\"The 'To' number +15005550001 is not a valid phone"
                                + " number.\",\"status\":400}")));

        ProcessInstance instance = reminders.remind("A-1003", "Kim", "+15005550001", "Thu 11 Dec, 11:00");

        // the job executor sends after the commit; Twilio's refusal fails the send job, which ends in an incident
        Incident incident = await().atMost(Duration.ofSeconds(20))
                .until(
                        () -> runtimeService
                                .createIncidentQuery()
                                .processInstanceId(instance.getId())
                                .incidentType(Incident.FAILED_JOB_HANDLER_TYPE)
                                .singleResult(),
                        found -> found != null);
        assertThat(incident.getActivityId()).isEqualTo("AwaitDelivery");
        assertThat(incident.getIncidentMessage()).contains("Twilio error 21211").doesNotContain("+15005550001");
        assertThat(isRunning(instance)).isTrue();
    }

    private Map<String, String> awaitSentMessage(String to) {
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> TWILIO.verify(postRequestedFor(urlEqualTo(MESSAGES))
                        .withHeader("Content-Type", containing("application/x-www-form-urlencoded"))));
        List<LoggedRequest> requests = TWILIO.findAll(postRequestedFor(urlEqualTo(MESSAGES)));
        assertThat(requests).hasSize(1);
        Map<String, String> form = decode(requests.get(0).getBodyAsString());
        assertThat(form.get("To")).isEqualTo(to);
        return form;
    }

    /** Sends a status callback signed as Twilio signs it (https://www.twilio.com/docs/usage/security). */
    private HttpResponse<String> callback(String statusCallback, String status, String errorCode) throws Exception {
        return postCallback(statusCallback, status, errorCode, null);
    }

    private HttpResponse<String> postCallback(
            String statusCallback, String status, String errorCode, String signatureOverride) throws Exception {
        Map<String, String> fields = new TreeMap<>();
        fields.put("AccountSid", ACCOUNT_SID);
        fields.put("MessageSid", "SM0123456789abcdef0123456789abcdef");
        fields.put("MessageStatus", status);
        if (errorCode != null) {
            fields.put("ErrorCode", errorCode);
        }
        StringBuilder signed = new StringBuilder(statusCallback);
        StringBuilder body = new StringBuilder();
        fields.forEach((name, value) -> {
            signed.append(name).append(value);
            body.append(body.isEmpty() ? "" : "&")
                    .append(name)
                    .append('=')
                    .append(URLEncoder.encode(value, StandardCharsets.UTF_8));
        });
        Mac mac = Mac.getInstance("HmacSHA1");
        mac.init(new SecretKeySpec(AUTH_TOKEN.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
        String signature = signatureOverride != null
                ? signatureOverride
                : Base64.getEncoder()
                        .encodeToString(mac.doFinal(signed.toString().getBytes(StandardCharsets.UTF_8)));
        String query = URI.create(statusCallback).getRawQuery();
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/operaton-sms/callbacks/twilio?" + query))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("X-Twilio-Signature", signature)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private boolean isRunning(ProcessInstance instance) {
        return runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .count()
                == 1;
    }

    private static Map<String, String> decode(String form) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String pair : form.split("&")) {
            int equals = pair.indexOf('=');
            fields.put(
                    URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
        }
        return fields;
    }
}
