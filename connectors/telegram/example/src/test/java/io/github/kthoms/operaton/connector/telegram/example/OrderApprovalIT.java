/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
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
 * Runs the order approval end to end: PostgreSQL in a container, the application with its long poller, and a Bot API
 * stub on a real port that delivers button presses as updates.
 */
@SpringBootTest
@Testcontainers
class OrderApprovalIT {

    private static final StubBotApi TELEGRAM = new StubBotApi();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @DynamicPropertySource
    static void telegram(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.telegram.bots.approvals.";
        registry.add(prefix + "base-url", () -> "http://127.0.0.1:" + TELEGRAM.port());
        registry.add(prefix + "poll-timeout", () -> "PT0S");
        registry.add(prefix + "retry-backoff", () -> "PT0.05S");
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @BeforeEach
    void resetStub() {
        TELEGRAM.reset();
    }

    /** Telegram numbers updates in increasing order and a poll confirms all before it: so must the tests. */
    private static final AtomicLong UPDATE_IDS = new AtomicLong(5000);

    private static String press(String callbackId, long userId, String username, String data) {
        return "{\"update_id\":" + UPDATE_IDS.incrementAndGet() + ",\"callback_query\":{\"id\":\"" + callbackId
                + "\",\"from\":{\"id\":"
                + userId + ",\"username\":\"" + username + "\"},\"message\":{\"message_id\":1001,\"chat\":{\"id\":42}},"
                + "\"data\":\"" + data + "\"}}";
    }

    private ProcessInstance startOrder(String orderId) {
        return runtimeService.startProcessInstanceByKey("order-approval", Map.of("orderId", orderId, "amount", 250));
    }

    private String endedAt(ProcessInstance instance) {
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instance.getId())
                                .finished()
                                .count())
                        .isEqualTo(1));
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityType("noneEndEvent")
                .singleResult()
                .getActivityId();
    }

    @Test
    void approvingInTelegramFinishesTheOrderAndMarksTheMessage() {
        ProcessInstance order = startOrder("ORD-1");

        assertThat(TELEGRAM.calls("sendMessage")).hasSize(1);
        assertThat(TELEGRAM.calls("sendMessage").get(0).body())
                .isEqualTo(
                        "{\"chat_id\":42,\"text\":\"Order <b>ORD-1</b> (250 EUR) needs approval.\",\"parse_mode\":\"HTML\","
                                + "\"reply_markup\":{\"inline_keyboard\":[[{\"text\":\"Approve\",\"callback_data\":\"approve:ORD-1\"},"
                                + "{\"text\":\"Reject\",\"callback_data\":\"reject:ORD-1\"}]]}}");

        TELEGRAM.addUpdate(press("cb-1", 7, "alice", "approve:ORD-1"));

        assertThat(endedAt(order)).isEqualTo("approved");
        assertThat(TELEGRAM.calls("editMessageText").get(0).body())
                .isEqualTo("{\"chat_id\":42,\"message_id\":1001,\"text\":\"Order <b>ORD-1</b> approved by @alice.\","
                        + "\"parse_mode\":\"HTML\"}");
        await().atMost(Duration.ofSeconds(5))
                .until(() -> !TELEGRAM.calls("answerCallbackQuery").isEmpty());
        assertThat(TELEGRAM.calls("answerCallbackQuery").get(0).body())
                .isEqualTo("{\"callback_query_id\":\"cb-1\",\"text\":\"Decision recorded\"}");
    }

    @Test
    void rejectingTakesTheOtherBranch() {
        ProcessInstance order = startOrder("ORD-2");

        TELEGRAM.addUpdate(press("cb-2", 7, "alice", "reject:ORD-2"));

        assertThat(endedAt(order)).isEqualTo("rejected");
        assertThat(TELEGRAM.calls("editMessageText").get(0).body()).contains("rejected by @alice");
    }

    @Test
    void aPressByAnUnauthorisedUserAndAStaleButtonChangeNothing() {
        ProcessInstance order = startOrder("ORD-3");

        TELEGRAM.addUpdate(press("cb-intruder", 99, "mallory", "approve:ORD-3"));
        TELEGRAM.addUpdate(press("cb-stale", 7, "alice", "approve:ORD-404"));

        await().atMost(Duration.ofSeconds(15))
                .until(() -> !TELEGRAM.calls("answerCallbackQuery").isEmpty());
        assertThat(TELEGRAM.calls("answerCallbackQuery")).hasSize(1);
        assertThat(TELEGRAM.calls("answerCallbackQuery").get(0).body())
                .isEqualTo("{\"callback_query_id\":\"cb-stale\",\"text\":\"This request is no longer open\","
                        + "\"show_alert\":true}");
        assertThat(runtimeService.getActiveActivityIds(order.getId())).containsExactly("decision");
        assertThat(
                        historyService
                                .createHistoricActivityInstanceQuery()
                                .processInstanceId(order.getId())
                                .finished()
                                .list()
                                .stream()
                                .map(HistoricActivityInstance::getActivityId))
                .doesNotContain("approved", "rejected");
    }

    @Test
    void whenTelegramRefusesTheQuestionTheOrderIsNotStarted() {
        TELEGRAM.failNext(
                "sendMessage",
                403,
                "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}");
        long before = runtimeService
                .createProcessInstanceQuery()
                .processDefinitionKey("order-approval")
                .count();

        assertThatThrownBy(() -> startOrder("ORD-4"))
                .hasMessageContaining("sendMessage failed with HTTP 403: Forbidden: bot was blocked by the user");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("order-approval")
                        .count())
                .isEqualTo(before);
    }
}
