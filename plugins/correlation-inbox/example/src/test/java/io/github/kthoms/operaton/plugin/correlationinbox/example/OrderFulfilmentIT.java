/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationInbox;
import io.github.kthoms.operaton.plugin.correlationinbox.CorrelationRequest;
import io.github.kthoms.operaton.plugin.correlationinbox.DeadReason;
import io.github.kthoms.operaton.plugin.correlationinbox.InboxEntry;
import io.github.kthoms.operaton.plugin.correlationinbox.InboxState;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the order process end to end against PostgreSQL with the real job executor: the payment webhook is
 * called over HTTP, possibly before the order is confirmed, and the inbox delivers the payment to the
 * order. Covers the early payment, a repeated webhook, an ambiguous payment that an operator resolves,
 * and a payment for an order that never comes.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "operaton.extensions.plugin.correlation-inbox.initial-delay=PT0.5S",
            "operaton.extensions.plugin.correlation-inbox.max-delay=PT1S",
            "operaton.extensions.plugin.correlation-inbox.backoff-multiplier=1.0"
        })
@Testcontainers
class OrderFulfilmentIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Value("${local.server.port}")
    int port;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    CorrelationInbox inbox;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final HttpClient http = HttpClient.newHttpClient();

    private String post(String path, String json) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        return response.body();
    }

    private void placeOrder(String orderId) throws IOException, InterruptedException {
        post("/orders", "{\"orderId\":\"" + orderId + "\"}");
    }

    private String pay(String paymentId, String orderId) throws IOException, InterruptedException {
        return post(
                "/payments", "{\"paymentId\":\"" + paymentId + "\",\"orderId\":\"" + orderId + "\",\"amount\":49.9}");
    }

    private Task taskOf(String orderId, String taskDefinitionKey) {
        return taskService
                .createTaskQuery()
                .processVariableValueEquals("orderId", orderId)
                .taskDefinitionKey(taskDefinitionKey)
                .singleResult();
    }

    private void confirm(String orderId) {
        Task task = taskOf(orderId, "confirmOrder");
        assertThat(task.getAssignee()).isEqualTo("alice");
        taskService.complete(task.getId());
    }

    private InboxEntry entry(String paymentId) {
        return inbox.findByMessageId(paymentId).orElseThrow(() -> new AssertionError("no entry " + paymentId));
    }

    @Test
    void aPaymentThatArrivesBeforeTheOrderIsConfirmedReachesTheOrder() throws Exception {
        String orderId = "order-" + UUID.randomUUID();
        String paymentId = "pay-" + UUID.randomUUID();
        placeOrder(orderId);

        // the provider is faster than alice: the order does not wait for the payment yet
        assertThat(pay(paymentId, orderId)).contains("\"state\":\"PENDING\"").contains("\"duplicate\":false");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            InboxEntry waiting = entry(paymentId);
            assertThat(waiting.state()).isEqualTo(InboxState.PENDING);
            assertThat(waiting.attempts()).isGreaterThanOrEqualTo(1);
        });
        assertThat(taskOf(orderId, "shipOrder")).isNull();

        confirm(orderId);

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(entry(paymentId).state()).isEqualTo(InboxState.DELIVERED));
        Task ship = taskOf(orderId, "shipOrder");
        assertThat(ship.getAssignee()).isEqualTo("bob");
        assertThat(runtimeService.getVariable(ship.getExecutionId(), "paymentId"))
                .isEqualTo(paymentId);
        assertThat(runtimeService.getVariable(ship.getExecutionId(), "amount")).isEqualTo(49.9d);
        assertThat(entry(paymentId).processInstanceId()).isEqualTo(ship.getProcessInstanceId());

        taskService.complete(ship.getId());
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(ship.getProcessInstanceId())
                        .activityId("orderShipped")
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aRepeatedWebhookIsDeliveredOnce() throws Exception {
        String orderId = "order-" + UUID.randomUUID();
        String paymentId = "pay-" + UUID.randomUUID();
        placeOrder(orderId);
        confirm(orderId);

        String first = pay(paymentId, orderId);
        String again = pay(paymentId, orderId);

        assertThat(first).contains("\"duplicate\":false");
        assertThat(again).contains("\"duplicate\":true");
        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(entry(paymentId).state()).isEqualTo(InboxState.DELIVERED));
        // the provider calls once more after the delivery: recognised, nothing happens
        assertThat(pay(paymentId, orderId)).contains("\"duplicate\":true").contains("\"state\":\"DELIVERED\"");
        assertThat(taskService
                        .createTaskQuery()
                        .processVariableValueEquals("orderId", orderId)
                        .taskDefinitionKey("shipOrder")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void anAmbiguousPaymentIsNotGuessedAndCanBeRetriedAfterTheOrdersAreFixed() throws Exception {
        String orderId = "order-" + UUID.randomUUID();
        String paymentId = "pay-" + UUID.randomUUID();
        // the shop sent the same order twice
        placeOrder(orderId);
        placeOrder(orderId);
        taskService
                .createTaskQuery()
                .processVariableValueEquals("orderId", orderId)
                .taskDefinitionKey("confirmOrder")
                .list()
                .forEach(task -> taskService.complete(task.getId()));

        pay(paymentId, orderId);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            InboxEntry dead = entry(paymentId);
            assertThat(dead.state()).isEqualTo(InboxState.DEAD);
            assertThat(dead.deadReason()).isEqualTo(DeadReason.AMBIGUOUS);
        });
        assertThat(taskService
                        .createTaskQuery()
                        .processVariableValueEquals("orderId", orderId)
                        .taskDefinitionKey("shipOrder")
                        .count())
                .isZero();

        // an operator cancels the duplicate order and retries the payment
        String duplicate = runtimeService
                .createProcessInstanceQuery()
                .variableValueEquals("orderId", orderId)
                .list()
                .get(0)
                .getId();
        runtimeService.deleteProcessInstance(duplicate, "duplicate order");
        String retried = post("/payments/inbox/" + entry(paymentId).id() + "/retry", "");
        assertThat(retried).contains("\"state\":\"PENDING\"").contains("\"attempts\":0");

        await().atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> assertThat(entry(paymentId).state()).isEqualTo(InboxState.DELIVERED));
        assertThat(taskOf(orderId, "shipOrder")).isNotNull();
    }

    @Test
    void aPaymentForAnOrderThatNeverComesExpires() {
        String paymentId = "pay-" + UUID.randomUUID();
        inbox.submit(CorrelationRequest.message(OrderService.PAYMENT_MESSAGE)
                .messageId(paymentId)
                .correlationKey("orderId", "order-that-never-comes")
                .ttl(Duration.ofSeconds(2))
                .build());

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            InboxEntry dead = entry(paymentId);
            assertThat(dead.state()).isEqualTo(InboxState.DEAD);
            assertThat(dead.deadReason()).isEqualTo(DeadReason.EXPIRED);
        });
    }

    @Test
    void aSubmitIsPartOfTheCallersSpringTransaction() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        String rolledBack = "pay-" + UUID.randomUUID();
        String committed = "pay-" + UUID.randomUUID();
        CorrelationRequest.Builder request = CorrelationRequest.message(OrderService.PAYMENT_MESSAGE)
                .correlationKey("orderId", "order-that-never-comes")
                .ttl(Duration.ofMinutes(5));

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    inbox.submit(request.messageId(rolledBack).build());
                    throw new IllegalStateException("the caller fails after submitting");
                }))
                .hasMessage("the caller fails after submitting");
        transaction.executeWithoutResult(
                status -> inbox.submit(request.messageId(committed).build()));

        assertThat(inbox.findByMessageId(rolledBack)).isEmpty();
        assertThat(inbox.findByMessageId(committed)).isPresent();
    }
}
