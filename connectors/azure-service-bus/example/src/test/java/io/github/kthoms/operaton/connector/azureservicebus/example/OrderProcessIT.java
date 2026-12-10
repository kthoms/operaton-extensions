/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceiverClient;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import com.azure.messaging.servicebus.models.SubQueue;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.azure.ServiceBusEmulatorContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The order process end to end: Service Bus in, process on PostgreSQL, Service Bus out to two topic subscriptions, and
 * a correlated message in. The queues, the topic and the subscriptions are the ones {@code servicebus/Config.json}
 * declares, which {@code compose.yaml} mounts as well.
 */
@SpringBootTest
@Testcontainers
class OrderProcessIT {

    static final ObjectMapper JSON = new ObjectMapper();
    static final Network NETWORK = Network.newNetwork();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    // Azure SQL Edge is the arm64 build of SQL Server, which the emulator accepts as its store; SQL Server itself runs
    // on
    // amd64 only
    @Container
    static MSSQLServerContainer sqlServer = new MSSQLServerContainer(sqlImage())
            .acceptLicense()
            .withNetwork(NETWORK)
            .withNetworkAliases("sqlserver");

    @Container
    static ServiceBusEmulatorContainer serviceBus = new ServiceBusEmulatorContainer(
                    DockerImageName.parse("mcr.microsoft.com/azure-messaging/servicebus-emulator:1.1.2"))
            .acceptLicense()
            .withNetwork(NETWORK)
            .withConfig(Transferable.of(readConfig()))
            .withMsSqlServerContainer(sqlServer);

    private static DockerImageName sqlImage() {
        String arch = System.getProperty("os.arch");
        return arch.equals("aarch64") || arch.equals("arm64")
                ? DockerImageName.parse("mcr.microsoft.com/azure-sql-edge:latest")
                        .asCompatibleSubstituteFor("mcr.microsoft.com/mssql/server")
                : DockerImageName.parse("mcr.microsoft.com/mssql/server:2022-latest");
    }

    private static String readConfig() {
        try {
            return java.nio.file.Files.readString(Path.of("servicebus/Config.json"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot read servicebus/Config.json", e);
        }
    }

    @DynamicPropertySource
    static void serviceBusProperties(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.azure-service-bus.connections.servicebus.connection-string",
                serviceBus::getConnectionString);
    }

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    @Test
    void placedOrderIsPaidConfirmedToBothSubscribersAndShipped() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        place("{\"orderId\":\"%s\",\"amount\":250,\"customer\":\"alice\"}".formatted(orderId));

        ServiceBusReceivedMessage notification = awaitEvent("notifications", orderId);
        JsonNode event = JSON.readTree(notification.getBody().toString());
        assertThat(event.get("status").asText()).isEqualTo("confirmed");
        assertThat(event.get("transactionId").asText()).isNotBlank();
        assertThat(notification.getSubject()).isEqualTo("order-confirmed");
        assertThat(notification.getApplicationProperties())
                .containsEntry("status", "confirmed")
                .containsEntry("operaton-business-key", orderId);

        // the audit subscription gets its own copy of the same event
        assertThat(awaitEvent("audit", orderId).getBody().toString()).contains(orderId);

        // the order waits for its shipment; the message is correlated with it by the business key
        await().atMost(Duration.ofSeconds(30))
                .until(() -> runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey(orderId)
                                .count()
                        == 1);
        send("shipments", "{\"orderId\":\"%s\",\"trackingNumber\":\"TRACK-1\"}".formatted(orderId));

        assertThat(endedAt(orderId)).isEqualTo("End_Shipped");
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(orderId)
                                .singleResult()
                                .getId())
                        .variableName("trackingNumber")
                        .singleResult()
                        .getValue())
                .isEqualTo("TRACK-1");
    }

    @Test
    void orderAboveTheLimitIsRejected() throws Exception {
        String orderId = "o-" + UUID.randomUUID();
        place("{\"orderId\":\"%s\",\"amount\":5000,\"customer\":\"bob\"}".formatted(orderId));

        ServiceBusReceivedMessage notification = awaitEvent("notifications", orderId);

        JsonNode event = JSON.readTree(notification.getBody().toString());
        assertThat(event.get("status").asText()).isEqualTo("rejected");
        assertThat(event.has("transactionId")).isFalse();
        assertThat(endedAt(orderId)).isEqualTo("End_Rejected");
    }

    @Test
    void messageThatIsNotAnOrderGoesToTheDeadLetterQueue() {
        place("this is not json");

        ServiceBusReceivedMessage dead = awaitDeadLetter("order-placed", "this is not json");

        assertThat(dead.getDeadLetterReason()).isEqualTo("operaton-mapping-failure");
        assertThat(dead.getDeadLetterErrorDescription()).contains("not valid JSON");
    }

    @Test
    void shipmentOfAnUnknownOrderStartsNothingAndEndsInTheDeadLetterQueue() {
        String orderId = "unknown-" + UUID.randomUUID();
        send("shipments", "{\"orderId\":\"%s\",\"trackingNumber\":\"T\"}".formatted(orderId));

        ServiceBusReceivedMessage dead = awaitDeadLetter("shipments", orderId);

        // no order waited for it: the engine refused it three times (the queue's MaxDeliveryCount)
        assertThat(dead.getDeadLetterReason()).isEqualTo("MaxDeliveryCountExceeded");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey(orderId)
                        .count())
                .isZero();
    }

    private static void place(String body) {
        send("order-placed", body);
    }

    private static ServiceBusClientBuilder client() {
        return new ServiceBusClientBuilder().connectionString(serviceBus.getConnectionString());
    }

    private static void send(String queue, String body) {
        try (ServiceBusSenderClient sender = client().sender().queueName(queue).buildClient()) {
            sender.sendMessage(new ServiceBusMessage(body));
        }
    }

    /** Receives (and completes) the messages of a topic subscription until one contains the text. */
    private static ServiceBusReceivedMessage awaitEvent(String subscription, String text) {
        return awaitMessage(
                () -> client().receiver()
                        .topicName("order-events")
                        .subscriptionName(subscription)
                        .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                        .disableAutoComplete()
                        .buildClient(),
                text);
    }

    private static ServiceBusReceivedMessage awaitDeadLetter(String queue, String text) {
        return awaitMessage(
                () -> client().receiver()
                        .queueName(queue)
                        .subQueue(SubQueue.DEAD_LETTER_QUEUE)
                        .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                        .disableAutoComplete()
                        .buildClient(),
                text);
    }

    private static ServiceBusReceivedMessage awaitMessage(
            java.util.function.Supplier<ServiceBusReceiverClient> receiverSupplier, String text) {
        List<ServiceBusReceivedMessage> found = new ArrayList<>();
        try (ServiceBusReceiverClient receiver = receiverSupplier.get()) {
            await().atMost(Duration.ofSeconds(90)).until(() -> {
                receiver.receiveMessages(10, Duration.ofSeconds(2)).forEach(message -> {
                    receiver.complete(message);
                    if (message.getBody().toString().contains(text)) {
                        found.add(message);
                    }
                });
                return !found.isEmpty();
            });
        }
        return found.get(0);
    }

    private String endedAt(String businessKey) {
        await().atMost(Duration.ofSeconds(60))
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
