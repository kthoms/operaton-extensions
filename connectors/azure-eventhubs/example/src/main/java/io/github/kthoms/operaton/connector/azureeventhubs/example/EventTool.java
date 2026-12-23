/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.example;

import com.azure.core.amqp.AmqpRetryOptions;
import com.azure.messaging.eventhubs.EventData;
import com.azure.messaging.eventhubs.EventDataBatch;
import com.azure.messaging.eventhubs.EventHubClientBuilder;
import com.azure.messaging.eventhubs.EventHubConsumerClient;
import com.azure.messaging.eventhubs.EventHubProducerClient;
import com.azure.messaging.eventhubs.models.CreateBatchOptions;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.azure.messaging.eventhubs.models.PartitionEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the walkthrough's events to the emulator and reads the alerts back, from the command line (see the README):
 *
 * <pre>
 * ./mvnw -q -pl example compile exec:java -Devent.hub=telemetry -Devent.body='{"shipmentId":"s-1","temperature":11.5}'
 * ./mvnw -q -pl example compile exec:java -Devent.read=alerts
 * </pre>
 *
 * <p>The connection string is the emulator's from {@code compose.yaml} (a public development key), or the environment
 * variable {@code EVENTHUBS_CONNECTION_STRING}; it is never printed. {@code ColdChainIT} sends and reads through the
 * same methods.
 */
public final class EventTool {

    /** The emulator of {@code compose.yaml}: its fixed, public development key. */
    static final String EMULATOR_CONNECTION_STRING =
            "Endpoint=sb://localhost;SharedAccessKeyName=RootManageSharedAccessKey;"
                    + "SharedAccessKey=SAS_KEY_VALUE;UseDevelopmentEmulator=true;";

    private static final Duration TRY_TIMEOUT = Duration.ofSeconds(30);

    private EventTool() {}

    public static void main(String[] args) {
        // the Azure SDK logs the life of every AMQP link at INFO and WARN: that would bury the tool's one line of
        // output
        if (LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) instanceof ch.qos.logback.classic.Logger root) {
            root.setLevel(ch.qos.logback.classic.Level.ERROR);
        }
        String connectionString = System.getenv("EVENTHUBS_CONNECTION_STRING");
        if (connectionString == null || connectionString.isBlank()) {
            connectionString = EMULATOR_CONNECTION_STRING;
        }
        String read = System.getProperty("event.read");
        if (read != null) {
            String group = System.getProperty("event.consumer-group", "monitor");
            List<EventData> events = read(connectionString, read, group, Duration.ofSeconds(5));
            System.out.printf("%d event(s) in event hub '%s' (consumer group '%s'):%n", events.size(), read, group);
            for (EventData event : events) {
                System.out.printf(
                        "  partition key %s, properties %s, body %s%n",
                        event.getPartitionKey(), event.getProperties(), event.getBodyAsString());
            }
            return;
        }
        String hub = required("event.hub");
        String body = required("event.body");
        String partitionKey = System.getProperty("event.partition-key");
        send(connectionString, hub, partitionKey, body);
        System.out.printf("Sent to event hub '%s': %s%n", hub, body);
    }

    private static String required(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("set -D" + property + "; usage: -Devent.hub=<event hub>"
                    + " -Devent.body=<json> [-Devent.partition-key=<key>], or -Devent.read=<event hub>"
                    + " [-Devent.consumer-group=<group>]");
        }
        return value;
    }

    /**
     * Sends one event, with the partition key when it is not {@code null}.
     *
     * @throws IllegalStateException when the event does not fit into a batch
     */
    public static void send(String connectionString, String hub, String partitionKey, String body) {
        try (EventHubProducerClient producer = new EventHubClientBuilder()
                .connectionString(connectionString, hub)
                .retryOptions(new AmqpRetryOptions().setTryTimeout(TRY_TIMEOUT))
                .buildProducerClient()) {
            CreateBatchOptions options = new CreateBatchOptions();
            if (partitionKey != null) {
                options.setPartitionKey(partitionKey);
            }
            EventDataBatch batch = producer.createBatch(options);
            if (!batch.tryAdd(new EventData(body))) {
                throw new IllegalStateException("the event does not fit into an Event Hubs batch");
            }
            producer.send(batch);
        }
    }

    /** Reads every partition of the event hub from the beginning, for {@code window} per partition. */
    public static List<EventData> read(String connectionString, String hub, String consumerGroup, Duration window) {
        try (EventHubConsumerClient consumer = new EventHubClientBuilder()
                .connectionString(connectionString, hub)
                .consumerGroup(consumerGroup)
                .retryOptions(new AmqpRetryOptions().setTryTimeout(TRY_TIMEOUT))
                .buildConsumerClient()) {
            List<EventData> found = new ArrayList<>();
            for (String partition : consumer.getPartitionIds()) {
                for (PartitionEvent event :
                        consumer.receiveFromPartition(partition, 100, EventPosition.earliest(), window)) {
                    found.add(event.getData());
                }
            }
            return found;
        }
    }
}
