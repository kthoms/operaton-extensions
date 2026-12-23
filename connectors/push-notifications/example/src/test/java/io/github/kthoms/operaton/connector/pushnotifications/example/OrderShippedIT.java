/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The shipment notification end to end against PostgreSQL: WireMock plays FCM and Google's OAuth2 endpoint (there is no
 * FCM emulator), the job executor runs the notification after the engine transaction commits.
 */
@SpringBootTest
@Testcontainers
class OrderShippedIT {

    static final String SEND = "/v1/projects/demo-project/messages:send";
    static final WireMockServer FCM = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        FCM.start();
        Runtime.getRuntime().addShutdownHook(new Thread(FCM::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void fcmProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.push-notifications.providers.fcm.test-base-url",
                () -> "http://localhost:" + FCM.port());
    }

    @Autowired
    OrderShipments shipments;

    @Autowired
    DeviceTokens deviceTokens;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    @BeforeEach
    void fcmAcceptsNotifications() {
        FCM.resetAll();
        FCM.stubFor(post(urlEqualTo("/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"access_token\":\"ya29.it\",\"expires_in\":3600}")));
        FCM.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"name\":\"projects/demo-project/messages/0:1\"}")));
    }

    @Test
    void anUnregisteredDeviceIsRemovedAfterTheNotification() {
        deviceTokens.register("carla", "phone-carla");
        deviceTokens.register("carla", "stale-tablet-carla");
        deviceTokens.register("carla", "watch-carla");
        FCM.stubFor(post(urlEqualTo(SEND))
                .withRequestBody(matchingJsonPath("$.message[?(@.token == 'stale-tablet-carla')]"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"error\":{\"status\":\"NOT_FOUND\",\"details\":[{\"@type\":\"type.googleapis.com/"
                                + "google.firebase.fcm.v1.FcmError\",\"errorCode\":\"UNREGISTERED\"}]}}")));

        ProcessInstance instance = shipments.shipped("A-1001", "carla");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .count()
                        == 0);
        assertThat(deviceTokens.of("carla")).containsExactly("phone-carla", "watch-carla");
        assertThat(variable(instance, "pushSentCount")).isEqualTo(2);
        assertThat(variable(instance, "pushInvalidCount")).isEqualTo(1);
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("RemoveInvalidTokens")
                        .count())
                .isEqualTo(1);
        for (String token : List.of("phone-carla", "stale-tablet-carla", "watch-carla")) {
            FCM.verify(1, requestsTo(token));
        }
        assertThat(FCM.findAll(requestsTo("phone-carla")).get(0).getBodyAsString())
                .contains("Your order A-1001 has shipped")
                .contains("\"orderId\":\"A-1001\"");
    }

    @Test
    void allDevicesValidEndsWithoutTouchingTheRegister() {
        deviceTokens.register("dev", "phone-dev");

        ProcessInstance instance = shipments.shipped("A-1002", "dev");

        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .count()
                        == 0);
        assertThat(deviceTokens.of("dev")).containsExactly("phone-dev");
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("RemoveInvalidTokens")
                        .count())
                .isZero();
    }

    @Test
    void aRateLimitedProviderFailsTheJobAndTheRetryCycleWaitsBeforeTheNextAttempt() {
        deviceTokens.register("erik", "phone-erik");
        FCM.stubFor(post(urlEqualTo(SEND))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "120")
                        .withBody("{}")));

        ProcessInstance instance = shipments.shipped("A-1003", "erik");

        Job job = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> managementService
                                .createJobQuery()
                                .processInstanceId(instance.getId())
                                .withException()
                                .singleResult(),
                        found -> found != null);
        assertThat(job.getFailedActivityId()).isEqualTo("SendShipmentNotification");
        assertThat(job.getExceptionMessage()).contains("HTTP 429").contains("max-retry-wait");
        assertThat(job.getRetries())
                .as("the retry cycle R3/PT1M leaves retries")
                .isPositive();
        assertThat(job.getDuedate())
                .as("a Retry-After above max-retry-wait must not retry at once: the cycle waits a minute")
                .isAfter(Date.from(Instant.now().plusSeconds(30)));
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .as("no incident while retries are left")
                .isZero();
        assertThat(deviceTokens.of("erik")).containsExactly("phone-erik");
        FCM.verify(1, requestsTo("phone-erik"));
    }

    private Object variable(ProcessInstance instance, String name) {
        return historyService
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    private static RequestPatternBuilder requestsTo(String token) {
        return postRequestedFor(urlEqualTo(SEND))
                .withRequestBody(matchingJsonPath("$.message[?(@.token == '" + token + "')]"));
    }
}
