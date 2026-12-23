/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.core.amqp.exception.AmqpException;
import com.azure.messaging.eventhubs.EventData;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.azure.AzuriteContainer;
import org.testcontainers.azure.EventHubsEmulatorContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The cold-chain process end to end (warm reading and inspection, reading in range, spoiled shipment): a temperature reading in from Event Hubs, the process on PostgreSQL, an alert out
 * to Event Hubs after the commit, and the inspector's report correlated back in. The event hubs are the ones {@code
 * eventhubs/Config.json} declares, which {@code compose.yaml} mounts as well.
 */
@SpringBootTest
@Testcontainers
class ColdChainIT {

    static final Network NETWORK = Network.newNetwork();

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    // Azurite holds the emulator's metadata and the consumer's checkpoints; its alias lets the emulator reach it
    @Container
    static AzuriteContainer azurite =
            new AzuriteContainer(DockerImageName.parse("mcr.microsoft.com/azure-storage/azurite:3.38.0")) {
                @Override
                protected void configure() {
                    super.configure();
                    // the storage SDK may be newer than the API versions Azurite knows
                    withCommand(
                            "azurite",
                            "--blobHost",
                            "0.0.0.0",
                            "--queueHost",
                            "0.0.0.0",
                            "--tableHost",
                            "0.0.0.0",
                            "--skipApiVersionCheck");
                }
            }.withNetwork(NETWORK).withNetworkAliases("azurite");

    @Container
    static EventHubsEmulatorContainer eventHubs = new EventHubsEmulatorContainer(
                    DockerImageName.parse("mcr.microsoft.com/azure-messaging/eventhubs-emulator:2.2.1"))
            .acceptLicense()
            .withNetwork(NETWORK)
            .withConfig(Transferable.of(readConfig()))
            .withAzuriteContainer(azurite);

    private static String readConfig() {
        try {
            return Files.readString(Path.of("eventhubs/Config.json"));
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot read eventhubs/Config.json", e);
        }
    }

    @DynamicPropertySource
    static void eventHubsProperties(DynamicPropertyRegistry registry) {
        String prefix = "operaton.extensions.connector.azure-eventhubs.connections.eventhubs.";
        registry.add(prefix + "connection-string", eventHubs::getConnectionString);
        registry.add(prefix + "checkpoint-connection-string", azurite::getConnectionString);
    }

    @Autowired
    HistoryService historyService;

    @Autowired
    RuntimeService runtimeService;

    @Test
    void aWarmReadingSendsAnAlertAndTheInspectionReportFinishesTheShipment() {
        String shipment = "s-" + UUID.randomUUID();
        send("telemetry", shipment, "{\"shipmentId\":\"%s\",\"temperature\":11.5}".formatted(shipment));

        // the process started from the reading and sent the alert once it committed
        EventData alert = awaitAlert(shipment);
        assertThat(alert.getBodyAsString()).contains("\"severity\":\"warning\"").contains("11.5");
        assertThat(alert.getPartitionKey()).isEqualTo(shipment);
        assertThat(alert.getProperties()).containsEntry("severity", "warning");
        await().atMost(Duration.ofSeconds(60))
                .until(() -> runtimeService
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey(shipment)
                                .count()
                        == 1);

        // the inspector's report is correlated with the waiting shipment by its business key
        send("inspections", null, "{\"shipmentId\":\"%s\",\"inspector\":\"maria\"}".formatted(shipment));

        await().atMost(Duration.ofSeconds(90))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(shipment)
                                .finished()
                                .count()
                        == 1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(shipment)
                                .singleResult()
                                .getId())
                        .variableName("inspector")
                        .singleResult()
                        .getValue())
                .isEqualTo("maria");
        assertThat(endEvents(shipment)).containsExactly("endInspected");
    }

    @Test
    void aReadingInRangeFinishesTheShipmentWithoutAnAlert() {
        String shipment = "s-" + UUID.randomUUID();
        send("telemetry", shipment, "{\"shipmentId\":\"%s\",\"temperature\":4}".formatted(shipment));

        await().atMost(Duration.ofSeconds(90))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(shipment)
                                .finished()
                                .count()
                        == 1);
        assertThat(readAlerts(shipment, Duration.ofSeconds(3))).isEmpty();
        assertThat(endEvents(shipment)).containsExactly("endOk");
    }

    @Test
    void aSpoiledReadingEndsAtTheErrorEndEventWithoutAnAlert() {
        String shipment = "s-" + UUID.randomUUID();
        send("telemetry", shipment, "{\"shipmentId\":\"%s\",\"temperature\":31}".formatted(shipment));

        await().atMost(Duration.ofSeconds(90))
                .until(() -> historyService
                                .createHistoricProcessInstanceQuery()
                                .processInstanceBusinessKey(shipment)
                                .finished()
                                .count()
                        == 1);
        assertThat(endEvents(shipment)).containsExactly("endSpoiled");
        assertThat(readAlerts(shipment, Duration.ofSeconds(3))).isEmpty();
    }

    /** The ids of the end events the shipment's process instance reached. */
    private List<String> endEvents(String shipment) {
        String processInstanceId = historyService
                .createHistoricProcessInstanceQuery()
                .processInstanceBusinessKey(shipment)
                .singleResult()
                .getId();
        return historyService.createHistoricActivityInstanceQuery().processInstanceId(processInstanceId).list().stream()
                .filter(activity -> "noneEndEvent".equals(activity.getActivityType())
                        || "errorEndEvent".equals(activity.getActivityType()))
                .map(activity -> activity.getActivityId())
                .toList();
    }

    /** Through the example's {@link EventTool}, the sender the README tells you to use. */
    private void send(String hub, String partitionKey, String body) {
        EventTool.send(eventHubs.getConnectionString(), hub, partitionKey, body);
    }

    private EventData awaitAlert(String shipment) {
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        while (System.nanoTime() < deadline) {
            List<EventData> found = readAlerts(shipment, Duration.ofSeconds(3));
            if (!found.isEmpty()) {
                assertThat(found).hasSize(1);
                return found.get(0);
            }
        }
        throw new AssertionError("no alert for " + shipment);
    }

    private static final Logger LOG = LoggerFactory.getLogger(ColdChainIT.class);

    /** Attempts of one read: the emulator now and then closes a receive link with an internal error. */
    private static final int READ_ATTEMPTS = 5;

    /**
     * Reads the alerts of the shipment. A receiver the service terminated (an {@code AmqpException} such as the
     * emulator's {@code INTERNAL_ERROR} "please retry", or the client's "The receiver client is terminated") is created
     * again and the read repeated, each retry logged with its cause; any other error fails at once, and so does a
     * terminated receiver that persists through {@value #READ_ATTEMPTS} attempts (all attached).
     */
    private List<EventData> readAlerts(String shipment, Duration window) {
        RuntimeException failure = null;
        for (int attempt = 1; attempt <= READ_ATTEMPTS; attempt++) {
            try {
                return EventTool.read(eventHubs.getConnectionString(), "alerts", "monitor", window).stream()
                        .filter(event -> event.getBodyAsString().contains(shipment))
                        .toList();
            } catch (RuntimeException e) {
                if (!isTerminatedReceiver(e)) {
                    throw e;
                }
                LOG.warn(
                        "reading the alerts, attempt {} of {}: the receiver was terminated: {}",
                        attempt,
                        READ_ATTEMPTS,
                        e.toString());
                if (failure == null) {
                    failure = new IllegalStateException(
                            "reading the alerts failed " + READ_ATTEMPTS + " times in a row", e);
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        throw failure;
    }

    private static boolean isTerminatedReceiver(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if ((t instanceof AmqpException amqp && amqp.isTransient())
                    || (t.getMessage() != null && t.getMessage().contains("The receiver client is terminated"))) {
                return true;
            }
        }
        return false;
    }
}
