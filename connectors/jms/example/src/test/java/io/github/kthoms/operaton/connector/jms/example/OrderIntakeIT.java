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
package io.github.kthoms.operaton.connector.jms.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSConsumer;
import jakarta.jms.JMSContext;
import jakarta.jms.Message;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.identity.User;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.activemq.ArtemisContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The order process end to end: legacy queue in, process on PostgreSQL, status topic out. */
@SpringBootTest
@Testcontainers
class OrderIntakeIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static ArtemisContainer artemis = new ArtemisContainer("apache/activemq-artemis:2.44.0");

    @DynamicPropertySource
    static void artemisProperties(DynamicPropertyRegistry registry) {
        registry.add("app.artemis.url", artemis::getBrokerUrl);
        registry.add("app.artemis.user", artemis::getUser);
        registry.add("app.artemis.password", artemis::getPassword);
    }

    @Autowired
    HistoryService historyService;

    @Autowired
    TaskService taskService;

    @Autowired
    IdentityService identityService;

    @Autowired
    ConnectionFactory connectionFactory;

    @Test
    void theSeedUsersAliceAndBobAreOrderClerks() {
        assertThat(identityService
                        .createUserQuery()
                        .memberOfGroup("orderClerks")
                        .list())
                .extracting(User::getId)
                .containsExactlyInAnyOrder("alice", "bob");
    }

    @Test
    void orderWithinTheCreditLimitIsAcceptedAndTheStatusIsPublishedAfterTheCommit() throws Exception {
        String orderNumber = "A-" + UUID.randomUUID();
        try (JMSContext subscriber = connectionFactory.createContext();
                JMSConsumer statuses = subscriber.createConsumer(
                        subscriber.createTopic("order.status"), "orderNumber = '" + orderNumber + "'")) {
            sendOrder("{\"orderNumber\":\"%s\",\"customer\":\"acme\",\"total\":250}".formatted(orderNumber));

            Message status = statuses.receive(30_000);

            assertThat(status).isInstanceOf(TextMessage.class);
            assertThat(((TextMessage) status).getText())
                    .contains("\"orderNumber\":\"%s\"".formatted(orderNumber))
                    .contains("\"status\":\"ACCEPTED\"");
            assertThat(status.getStringProperty("status")).isEqualTo("ACCEPTED");
            assertThat(status.getJMSType()).isEqualTo("order-status");
            assertThat(status.getJMSCorrelationID()).isEqualTo(orderNumber);
            assertThat(status.getStringProperty("operatonBusinessKey")).isEqualTo(orderNumber);
            assertThat(endedAt(orderNumber)).isEqualTo("End_Accepted");
        }
    }

    @Test
    void orderAboveTheCreditLimitIsReviewedByAClerkAndThenDeclined() throws Exception {
        String orderNumber = "D-" + UUID.randomUUID();
        try (JMSContext subscriber = connectionFactory.createContext();
                JMSConsumer statuses = subscriber.createConsumer(
                        subscriber.createTopic("order.status"), "orderNumber = '" + orderNumber + "'")) {
            sendOrder("{\"orderNumber\":\"%s\",\"customer\":\"bob\",\"total\":5000}".formatted(orderNumber));

            Task review = await().atMost(Duration.ofSeconds(30))
                    .until(
                            () -> taskService
                                    .createTaskQuery()
                                    .processInstanceBusinessKey(orderNumber)
                                    .taskCandidateUser("alice")
                                    .singleResult(),
                            task -> task != null);
            assertThat(review.getTaskDefinitionKey()).isEqualTo("Task_ReviewDeclined");
            assertThat(statuses.receiveNoWait())
                    .as("nothing is published before the review")
                    .isNull();
            taskService.complete(review.getId());

            Message status = statuses.receive(30_000);

            assertThat(status).isNotNull();
            assertThat(status.getStringProperty("status")).isEqualTo("DECLINED");
            assertThat(endedAt(orderNumber)).isEqualTo("End_Declined");
        }
    }

    @Test
    void messageThatIsNotAnOrderGoesToTheDeadLetterQueue() throws Exception {
        String marker = "bad-" + UUID.randomUUID();
        sendOrder("this is not json " + marker);

        try (JMSContext reader = connectionFactory.createContext();
                JMSConsumer dead = reader.createConsumer(reader.createQueue("legacy.orders.dlq"))) {
            Message message = await().atMost(Duration.ofSeconds(30)).until(() -> dead.receive(500), m -> m != null);

            assertThat(((TextMessage) message).getText()).isEqualTo("this is not json " + marker);
            assertThat(message.getStringProperty("dltReason")).contains("not valid JSON");
            assertThat(message.getStringProperty("dltOriginalDestination")).isEqualTo("legacy.orders");
        }
    }

    private void sendOrder(String body) {
        try (JMSContext context = connectionFactory.createContext()) {
            context.createProducer().send(context.createQueue("legacy.orders"), body);
        }
    }

    private String endedAt(String businessKey) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(businessKey)
                                .finished()
                                .count()
                        == 1);
        String instanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(businessKey)
                .singleResult()
                .getId();
        return historyService.createHistoricActivityInstanceQuery().processInstanceId(instanceId).list().stream()
                .filter(a -> "noneEndEvent".equals(a.getActivityType()))
                .findFirst()
                .orElseThrow()
                .getActivityId();
    }
}
