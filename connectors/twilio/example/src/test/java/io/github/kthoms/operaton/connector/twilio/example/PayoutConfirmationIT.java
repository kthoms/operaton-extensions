/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.example;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.history.HistoricVariableUpdate;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the payout confirmation end to end against PostgreSQL, with WireMock standing in for the Twilio Messaging
 * and Verify APIs. Shapes follow the API references: Verify
 * (https://www.twilio.com/docs/verify/api/verification, .../verification-check) and Message create
 * (https://www.twilio.com/docs/messaging/api/message-resource).
 */
@SpringBootTest
@Testcontainers
class PayoutConfirmationIT {

    static final String PHONE = "+15558675310";
    static final String VERIFY_SERVICE = "VA" + "0".repeat(32);
    static final String ACCOUNT = "AC" + "0".repeat(32);
    static final String VERIFICATIONS = "/v2/Services/" + VERIFY_SERVICE + "/Verifications";
    static final String CHECK = "/v2/Services/" + VERIFY_SERVICE + "/VerificationCheck";
    static final String MESSAGES = "/2010-04-01/Accounts/" + ACCOUNT + "/Messages.json";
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
        String base = "http://localhost:" + TWILIO.port();
        String prefix = "operaton.extensions.connector.twilio.accounts.finance.";
        registry.add(prefix + "base-url", () -> base + "/2010-04-01");
        registry.add(prefix + "verify-base-url", () -> base + "/v2");
        registry.add(prefix + "retry-delay", () -> "PT0.01S");
    }

    @Autowired
    PayoutService service;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void stubTwilio() {
        TWILIO.resetAll();
        TWILIO.stubFor(post(urlPathMatching(VERIFICATIONS))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"VE" + "1".repeat(32) + "\",\"to\":\"" + PHONE
                                + "\",\"channel\":\"sms\",\"status\":\"pending\",\"valid\":false}")));
        TWILIO.stubFor(post(urlPathMatching(MESSAGES))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"SM" + "1".repeat(32) + "\",\"status\":\"queued\",\"to\":\"" + PHONE
                                + "\",\"from\":\"+15005550006\",\"num_segments\":\"1\",\"num_media\":\"0\"}")));
    }

    private static void stubCheck(String code, String status) {
        TWILIO.stubFor(post(urlPathMatching(CHECK))
                .withRequestBody(containing("Code=" + code))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"VE" + "1".repeat(32) + "\",\"to\":\"" + PHONE
                                + "\",\"channel\":\"sms\",\"status\":\"" + status + "\",\"valid\":"
                                + "approved".equals(status) + "}")));
    }

    private String start() {
        return service.request("P-100", "EUR 12,500.00", PHONE);
    }

    private Task awaitCodeTask(String processInstanceId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(processInstanceId)
                                .taskDefinitionKey("enterCode")
                                .count())
                        .isEqualTo(1));
        return taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey("enterCode")
                .singleResult();
    }

    private void awaitEnded(String processInstanceId) {
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .finished()
                                .count())
                        .isEqualTo(1));
    }

    private List<String> activities(String processInstanceId) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(processInstanceId)
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
    }

    /** The code is in no runtime variable, historic variable or historic variable update, by value and by name. */
    private void assertCodeNowhere(String processInstanceId, String code) {
        assertThat(runtimeService
                        .createVariableInstanceQuery()
                        .processInstanceIdIn(processInstanceId)
                        .list())
                .noneMatch(v -> code.equals(String.valueOf(v.getValue())) || "otp".equals(v.getName()));
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .list())
                .noneMatch(v -> code.equals(String.valueOf(v.getValue())) || "otp".equals(v.getName()));
        assertThat(historyService
                        .createHistoricDetailQuery()
                        .processInstanceId(processInstanceId)
                        .variableUpdates()
                        .list())
                .noneMatch(d -> d instanceof HistoricVariableUpdate u
                        && (code.equals(String.valueOf(u.getValue())) || "otp".equals(u.getVariableName())));
    }

    @Test
    void aCorrectCodeReleasesThePayoutAndTextsTheNotice() {
        stubCheck("123456", "approved");
        String id = start();

        service.enterCode(awaitCodeTask(id).getId(), "123456");
        awaitEnded(id);

        assertThat(activities(id))
                .contains("sendCode", "checkCode", "notify", "released")
                .doesNotContain("codeExpired", "codeLocked");
        TWILIO.verify(
                1,
                postRequestedFor(urlPathMatching(VERIFICATIONS))
                        .withHeader("Authorization", containing("Basic "))
                        .withRequestBody(equalTo("To=%2B15558675310&Channel=sms&Locale=en")));
        TWILIO.verify(
                1,
                postRequestedFor(urlPathMatching(MESSAGES))
                        .withRequestBody(equalTo("To=%2B15558675310&From=%2B15005550006"
                                + "&Body=Payout+P-100+of+EUR+12%2C500.00+was+confirmed+and+released.")));
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(id)
                        .variableName("noticeStatus")
                        .singleResult()
                        .getValue())
                .isEqualTo("queued");
    }

    @Test
    void aWrongCodeAsksAgainAndTheRightCodeThenReleases() {
        stubCheck("000000", "pending");
        stubCheck("123456", "approved");
        String id = start();
        Task first = awaitCodeTask(id);

        service.enterCode(first.getId(), "000000");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(taskService
                                .createTaskQuery()
                                .processInstanceId(id)
                                .taskDefinitionKey("enterCode")
                                .taskId(first.getId())
                                .count())
                        .isZero());
        Task second = awaitCodeTask(id);
        assertThat(runtimeService.getVariable(id, "code"))
                .as("the code is removed after the check")
                .isNull();
        TWILIO.verify(0, postRequestedFor(urlPathMatching(MESSAGES)));

        service.enterCode(second.getId(), "123456");
        awaitEnded(id);
        assertCodeNowhere(id, "123456");
        assertCodeNowhere(id, "000000");

        assertThat(activities(id)).contains("released");
        TWILIO.verify(2, postRequestedFor(urlPathMatching(CHECK)));
        TWILIO.verify(1, postRequestedFor(urlPathMatching(MESSAGES)));
    }

    @Test
    void anExpiredOrAlreadyUsedCodeRestartsTheVerificationWithANewCode() {
        // also what an approver meets after a lost answer: Twilio approved, the call failed, the completion rolled
        // back, and the same code is now answered with 404
        TWILIO.stubFor(post(urlPathMatching(CHECK))
                .inScenario("expiry")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":20404,\"message\":\"The requested resource was not found\","
                                + "\"more_info\":\"https://www.twilio.com/docs/errors/20404\",\"status\":404}"))
                .willSetStateTo("renewed"));
        TWILIO.stubFor(post(urlPathMatching(CHECK))
                .inScenario("expiry")
                .whenScenarioStateIs("renewed")
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"sid\":\"VE" + "1".repeat(32) + "\",\"to\":\"" + PHONE
                                + "\",\"channel\":\"sms\",\"status\":\"approved\",\"valid\":true}")));
        String id = start();
        Task first = awaitCodeTask(id);

        service.enterCode(first.getId(), "123456");

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            TWILIO.verify(2, postRequestedFor(urlPathMatching(VERIFICATIONS)));
            assertThat(taskService
                            .createTaskQuery()
                            .processInstanceId(id)
                            .taskDefinitionKey("enterCode")
                            .count())
                    .isEqualTo(1);
        });
        assertThat(taskService.createTaskQuery().taskId(first.getId()).count())
                .as("a fresh task for the new code")
                .isZero();
        TWILIO.verify(0, postRequestedFor(urlPathMatching(MESSAGES)));

        service.enterCode(awaitCodeTask(id).getId(), "123456");
        awaitEnded(id);

        assertThat(activities(id)).contains("expired", "released");
        assertCodeNowhere(id, "123456");
        TWILIO.verify(1, postRequestedFor(urlPathMatching(MESSAGES)));
    }

    @Test
    void tooManyWrongCodesLockTheConfirmationThroughTheTwilioCodeSelector() {
        TWILIO.stubFor(post(urlPathMatching(CHECK))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":60202,\"message\":\"Max check attempts reached\","
                                + "\"more_info\":\"https://www.twilio.com/docs/errors/60202\",\"status\":429}")));
        String id = start();

        service.enterCode(awaitCodeTask(id).getId(), "111111");
        awaitEnded(id);
        assertCodeNowhere(id, "111111");

        assertThat(activities(id)).contains("locked", "codeLocked").doesNotContain("released");
        // a Verify limit is a result, not throttling: no retry inside the call
        TWILIO.verify(1, postRequestedFor(urlPathMatching(CHECK)));
    }

    @Test
    void anUnavailableTwilioEndsInAnIncidentAndTheCodeIsNotSentTwice() {
        TWILIO.stubFor(post(urlPathMatching(VERIFICATIONS))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withBody("{\"code\":20503,\"message\":\"Unavailable\",\"status\":503}")));
        String id = start();

        await().atMost(Duration.ofSeconds(60))
                .untilAsserted(() -> assertThat(runtimeService
                                .createIncidentQuery()
                                .processInstanceId(id)
                                .count())
                        .isEqualTo(1));
        assertThat(runtimeService
                        .createIncidentQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getIncidentMessage())
                .contains("HTTP 503")
                .doesNotContain("5558675310");
        // a send is never repeated after a server error, so one request per job execution; R1 allows one retry
        assertThat(TWILIO.countRequestsMatching(
                                postRequestedFor(urlPathMatching(VERIFICATIONS)).build())
                        .getCount())
                .isLessThanOrEqualTo(2);
    }
}
