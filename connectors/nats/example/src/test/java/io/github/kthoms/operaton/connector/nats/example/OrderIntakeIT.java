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
package io.github.kthoms.operaton.connector.nats.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.nats.client.Connection;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.PullSubscribeOptions;
import io.nats.client.api.AckPolicy;
import io.nats.client.api.ConsumerConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The order process end to end: ORDERS stream in, process on PostgreSQL, ORDER_STATUS stream out. */
@SpringBootTest
@Testcontainers
class OrderIntakeIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    static GenericContainer<?> nats = new GenericContainer<>(DockerImageName.parse("nats:2.12.15-alpine"))
            .withCommand("-js")
            .withExposedPorts(4222)
            .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));

    @DynamicPropertySource
    static void natsProperties(DynamicPropertyRegistry registry) {
        registry.add("app.nats.url", () -> "nats://" + nats.getHost() + ":" + nats.getMappedPort(4222));
    }

    private static Connection client;

    @Autowired
    HistoryService historyService;

    @Autowired
    TaskService taskService;

    @Autowired
    IdentityService identityService;

    @AfterAll
    static void closeClient() throws InterruptedException {
        if (client != null) {
            client.close();
        }
    }

    private static synchronized Connection client() throws Exception {
        if (client == null) {
            client = Nats.connect(new Options.Builder()
                    .server("nats://" + nats.getHost() + ":" + nats.getMappedPort(4222))
                    .build());
        }
        return client;
    }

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
    void orderWithinTheCreditLimitIsAcceptedAndTheStatusIsStoredInTheStreamAfterTheCommit() throws Exception {
        String orderNumber = "A-" + UUID.randomUUID();

        publishOrder("{\"orderNumber\":\"%s\",\"customer\":\"acme\",\"total\":250}".formatted(orderNumber));

        Message status = awaitStatus(orderNumber, "accepted");
        assertThat(new String(status.getData(), StandardCharsets.UTF_8))
                .contains("\"orderNumber\":\"%s\"".formatted(orderNumber))
                .contains("\"status\":\"ACCEPTED\"");
        assertThat(status.getHeaders().getFirst("Order-Status")).isEqualTo("ACCEPTED");
        assertThat(status.getHeaders().getFirst("Operaton-Business-Key")).isEqualTo(orderNumber);
        assertThat(status.getHeaders().getFirst("Nats-Msg-Id")).isEqualTo(orderNumber + "-ACCEPTED");
        assertThat(endedAt(orderNumber)).isEqualTo("End_Accepted");
    }

    @Test
    void orderAboveTheCreditLimitIsReviewedByAClerkAndThenDeclined() throws Exception {
        String orderNumber = "D-" + UUID.randomUUID();

        publishOrder("{\"orderNumber\":\"%s\",\"customer\":\"bob\",\"total\":5000}".formatted(orderNumber));

        Task review = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> taskService
                                .createTaskQuery()
                                .processInstanceBusinessKey(orderNumber)
                                .taskCandidateUser("alice")
                                .singleResult(),
                        task -> task != null);
        assertThat(review.getTaskDefinitionKey()).isEqualTo("Task_ReviewDeclined");
        assertThat(statuses(orderNumber, "declined"))
                .as("nothing is published before the review")
                .isEmpty();
        taskService.complete(review.getId());

        Message status = awaitStatus(orderNumber, "declined");
        assertThat(status.getHeaders().getFirst("Order-Status")).isEqualTo("DECLINED");
        assertThat(endedAt(orderNumber)).isEqualTo("End_Declined");
    }

    @Test
    void messageThatIsNotAnOrderGoesToTheDeadLetterStream() throws Exception {
        String marker = "bad-" + UUID.randomUUID();

        publishOrder("this is not json " + marker);

        Message letter = await().atMost(Duration.ofSeconds(30))
                .until(
                        () -> read("DEAD_LETTERS", "dlq.orders").stream()
                                .filter(m -> new String(m.getData(), StandardCharsets.UTF_8).endsWith(marker))
                                .findFirst()
                                .orElse(null),
                        m -> m != null);
        assertThat(letter.getHeaders().getFirst("Dlt-Reason")).contains("not valid JSON");
        assertThat(letter.getHeaders().getFirst("Dlt-Original-Stream")).isEqualTo("ORDERS");
    }

    private void publishOrder(String body) throws Exception {
        client().jetStream().publish("orders.received", body.getBytes(StandardCharsets.UTF_8));
    }

    private Message awaitStatus(String orderNumber, String status) {
        return await().atMost(Duration.ofSeconds(30))
                .until(() -> statuses(orderNumber, status).stream().findFirst().orElse(null), m -> m != null);
    }

    private List<Message> statuses(String orderNumber, String status) throws Exception {
        return read("ORDER_STATUS", "orders.status." + status).stream()
                .filter(m -> orderNumber.equals(m.getHeaders().getFirst("Order-Number")))
                .toList();
    }

    /** Reads the stream with a throw-away consumer of the test; the application's consumers are not touched. */
    private List<Message> read(String stream, String subject) throws Exception {
        JetStreamSubscription subscription = client().jetStream()
                .subscribe(
                        subject,
                        PullSubscribeOptions.builder().stream(stream)
                                .configuration(ConsumerConfiguration.builder()
                                        .name("it-"
                                                + UUID.randomUUID().toString().substring(0, 8))
                                        .inactiveThreshold(Duration.ofSeconds(30))
                                        .ackPolicy(AckPolicy.None)
                                        .build())
                                .build());
        List<Message> messages = new ArrayList<>();
        List<Message> batch;
        do {
            batch = subscription.fetch(100, Duration.ofMillis(500));
            messages.addAll(batch);
        } while (!batch.isEmpty());
        subscription.unsubscribe();
        return messages;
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
