/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The shipment notification end to end against PostgreSQL: WireMock plays FCM and Google's OAuth2 endpoint (there is no
 * FCM emulator) with the mappings of {@code example/wiremock/mappings}: {@code stale-*} devices are unregistered,
 * {@code rate-*} devices are rate limited, every other device is accepted. The job executor runs the notification after
 * the engine transaction commits.
 */
@SpringBootTest
@Testcontainers
class OrderShippedIT {

    static final String SEND = "/v1/projects/demo-project/messages:send";
    static final WireMockServer FCM = TestSupport.startServer();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(FCM::stop));
    }

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void fcmProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.push-notifications.providers.fcm.test-base-url",
                () -> "http://127.0.0.1:" + FCM.port());
    }

    @Autowired
    OrderShipments shipments;

    @Autowired
    DemoController demo;

    @Autowired
    DeviceTokens deviceTokens;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    @BeforeEach
    void fcmAnswersLikeTheMappingsOfTheExample() {
        // the stubs are the files of example/wiremock/mappings, the same ones the offline demo mounts into WireMock
        FCM.resetRequests();
        FCM.resetToDefaultMappings();
    }

    @Test
    void anUnregisteredDeviceIsRemovedAfterTheNotification() {
        deviceTokens.register("carla", "phone-carla");
        deviceTokens.register("carla", "stale-tablet-carla");
        deviceTokens.register("carla", "watch-carla");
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
    void theRegisterRefusesBadInputAndTooManyDevices() {
        assertThatThrownBy(() -> demo.registerDevice(new DemoController.DeviceRegistration("bad customer!", "t")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> demo.registerDevice(new DemoController.DeviceRegistration("gina", "has space")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        for (int i = 0; i < DeviceTokens.MAX_TOKENS_PER_CUSTOMER; i++) {
            demo.registerDevice(new DemoController.DeviceRegistration("gina", "phone-gina-" + i % 10));
        }
        demo.registerDevice(new DemoController.DeviceRegistration("gina", "phone-gina-0"));
        assertThat(demo.devices("gina")).hasSize(DeviceTokens.MAX_TOKENS_PER_CUSTOMER);
        assertThatThrownBy(() -> demo.registerDevice(new DemoController.DeviceRegistration("gina", "one-too-many")))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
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
        deviceTokens.register("erik", "rate-limited-erik");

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
        assertThat(deviceTokens.of("erik")).containsExactly("rate-limited-erik");
        FCM.verify(1, requestsTo("rate-limited-erik"));
    }

    @Test
    void theDemoEntryPointRegistersADeviceAndShipsAnOrder() {
        demo.registerDevice(new DemoController.DeviceRegistration("frida", "phone-frida"));

        var started = demo.shipped("A-1004", "frida");

        String instanceId = started.get("processInstanceId");
        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .count()
                        == 0);
        assertThat(demo.devices("frida")).containsExactly("phone-frida");
        FCM.verify(1, requestsTo("phone-frida"));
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
