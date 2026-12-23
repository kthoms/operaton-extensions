/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import com.azure.messaging.eventhubs.EventData;
import com.azure.messaging.eventhubs.EventDataBatch;
import com.azure.messaging.eventhubs.EventHubClientBuilder;
import com.azure.messaging.eventhubs.EventHubConsumerClient;
import com.azure.messaging.eventhubs.EventHubProducerClient;
import com.azure.messaging.eventhubs.models.CreateBatchOptions;
import com.azure.messaging.eventhubs.models.EventPosition;
import com.azure.messaging.eventhubs.models.PartitionEvent;
import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobContainerClientBuilder;
import com.azure.storage.blob.models.BlobItem;
import com.azure.storage.blob.models.BlobListDetails;
import com.azure.storage.blob.models.ListBlobsOptions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.testcontainers.azure.AzuriteContainer;
import org.testcontainers.azure.EventHubsEmulatorContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.DockerImageName;

/**
 * One Event Hubs emulator and one Azurite (its backing store, which also holds the checkpoints of the tests) per test
 * JVM, on one Docker network, started on first use and removed by Ryuk when the JVM ends. Random host ports only.
 * Helpers send and read independent of the code under test.
 *
 * <p>The emulator has no management API: every event hub and consumer group a test uses is declared in {@link
 * #config()} and exists from the start. The emulator accepts at most 10 event hubs: all 10 are used. Hubs and their events live as long
 * as the JVM, so a test reads only events that carry a token it made up.
 *
 * <p>Licence terms: starting the emulator accepts Microsoft's Event Hubs emulator licence (see the README).
 */
public final class EmulatorSupport {

    /** Pinned: the emulator tag and the Azurite tag the tests ran against. */
    static final String EMULATOR_IMAGE = "mcr.microsoft.com/azure-messaging/eventhubs-emulator:2.2.1";

    static final String AZURITE_IMAGE = "mcr.microsoft.com/azure-storage/azurite:3.38.0";

    /** Two partitions: the outbound tests, and the inbound tests of {@link #OUT_GROUPS}. */
    public static final String OUT = "out";
    /** One partition, many consumer groups: the inbound tests. */
    public static final String IN = "in";
    /** Two partitions: inbound with more than one partition. */
    public static final String IN2 = "in2";

    /** The consumer groups of {@link #IN} and {@link #IN2}, one per test so that tests do not share checkpoints. */
    public static final List<String> GROUPS = List.of(
            "start",
            "correlate",
            "startmsg",
            "checkpoint",
            "skip",
            "block",
            "failfast",
            "multi",
            "nocontainer",
            "engine",
            "rebalance");

    /**
     * The consumer groups of {@link #OUT}, for the inbound tests that need two partitions and must not put events into
     * {@link #IN} or {@link #IN2}, whose consumers fail on foreign events (the outbound tests read {@link #OUT} with
     * {@code $Default} and only the events of their own token).
     */
    public static final List<String> OUT_GROUPS = List.of("ownership", "cpfail", "recovery");

    /** The inbound tests that own a hub, so that one test's events (a poison event) never reach another's consumer. */
    static final List<String> OWN_HUBS =
            List.of("start", "checkpoint", "correlate", "startmsg", "block", "skip", "shutdown");

    /** The event hub the inbound test of that name owns. */
    public static String hub(String test) {
        if (!OWN_HUBS.contains(test)) {
            throw new IllegalArgumentException("no own hub for " + test);
        }
        return "in-" + test;
    }

    private static AzuriteContainer azurite;
    private static EventHubsEmulatorContainer emulator;

    private EmulatorSupport() {}

    /** The configuration of the emulator: the hubs and consumer groups of the tests. */
    static String config() {
        StringBuilder groups = new StringBuilder();
        for (String group : GROUPS) {
            groups.append(groups.length() == 0 ? "" : ",")
                    .append("{\"Name\":\"")
                    .append(group)
                    .append("\"}");
        }
        StringBuilder outGroups = new StringBuilder();
        for (String group : OUT_GROUPS) {
            outGroups
                    .append(outGroups.length() == 0 ? "" : ",")
                    .append("{\"Name\":\"")
                    .append(group)
                    .append("\"}");
        }
        StringBuilder own = new StringBuilder();
        for (String test : OWN_HUBS) {
            own.append(
                    ",{\"Name\":\"in-%s\",\"PartitionCount\":\"1\",\"ConsumerGroups\":[%s]}".formatted(test, groups));
        }
        return """
                {"UserConfig":{"NamespaceConfig":[{"Type":"EventHub","Name":"emulatorNs1","Entities":[
                  {"Name":"%s","PartitionCount":"2","ConsumerGroups":[%s]},
                  {"Name":"%s","PartitionCount":"1","ConsumerGroups":[%s]},
                  {"Name":"%s","PartitionCount":"2","ConsumerGroups":[%s]}%s
                ]}],"LoggingConfig":{"Type":"File"}}}
                """.formatted(OUT, outGroups, IN, groups, IN2, groups, own.toString());
    }

    public static synchronized void ensureStarted() {
        if (emulator != null) {
            return;
        }
        Network network = Network.newNetwork();
        // --skipApiVersionCheck: the storage SDK may be newer than the API versions Azurite knows
        azurite = new AzuriteContainer(DockerImageName.parse(AZURITE_IMAGE)) {
            @Override
            protected void configure() {
                super.configure();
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
        }.withNetwork(network).withNetworkAliases("azurite");
        EventHubsEmulatorContainer container = new EventHubsEmulatorContainer(DockerImageName.parse(EMULATOR_IMAGE))
                .acceptLicense()
                .withNetwork(network)
                .withConfig(Transferable.of(config()))
                .withAzuriteContainer(azurite);
        container.start();
        emulator = container;
    }

    /** The namespace connection string of the emulator (it carries {@code UseDevelopmentEmulator=true}). */
    public static String connectionString() {
        ensureStarted();
        return emulator.getConnectionString();
    }

    /** The Azurite connection string, for the checkpoints. */
    public static String storageConnectionString() {
        ensureStarted();
        return azurite.getConnectionString();
    }

    /** A connection to the emulator with Azurite as checkpoint store. */
    public static AzureConnectionConfig connectionConfig() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(connectionString());
        config.setCheckpointConnectionString(storageConnectionString());
        config.setEmulator(true);
        config.setSendTimeout(Duration.ofSeconds(20));
        config.setMaxRetries(1);
        config.setStartupTimeout(Duration.ofSeconds(60));
        return config;
    }

    /** Sends one event to the hub, independent of the code under test. */
    public static void send(String hub, String partitionKey, String body) {
        try (EventHubProducerClient producer = new EventHubClientBuilder()
                .connectionString(connectionString(), hub)
                .buildProducerClient()) {
            CreateBatchOptions options = new CreateBatchOptions();
            if (partitionKey != null) {
                options.setPartitionKey(partitionKey);
            }
            EventDataBatch batch = producer.createBatch(options);
            if (!batch.tryAdd(new EventData(body))) {
                throw new IllegalStateException("event too large for a batch");
            }
            producer.send(batch);
        }
    }

    /** Sends one event to one partition of the hub, independent of the code under test. */
    public static void sendToPartition(String hub, String partitionId, String body) {
        try (EventHubProducerClient producer = new EventHubClientBuilder()
                .connectionString(connectionString(), hub)
                .buildProducerClient()) {
            EventDataBatch batch = producer.createBatch(new CreateBatchOptions().setPartitionId(partitionId));
            if (!batch.tryAdd(new EventData(body))) {
                throw new IllegalStateException("event too large for a batch");
            }
            producer.send(batch);
        }
    }

    /** The sequence number of the last event in a partition of the hub, -1 when it is empty. */
    public static long lastSequenceNumber(String hub, String partitionId) {
        try (EventHubConsumerClient consumer = new EventHubClientBuilder()
                .connectionString(connectionString(), hub)
                .consumerGroup("$Default")
                .buildConsumerClient()) {
            return consumer.getPartitionProperties(partitionId).getLastEnqueuedSequenceNumber();
        }
    }

    /**
     * The metadata value {@code key} of the checkpoint ({@code kind} {@code checkpoint}) or ownership ({@code kind}
     * {@code ownership}) blobs of a container, by partition id, read independent of the code under test. The blob
     * checkpoint store keeps the sequence number as {@code sequencenumber} and the owner as {@code ownerid}.
     */
    public static Map<String, String> blobMetadata(String container, String kind, String key) {
        BlobContainerClient client = checkpointContainer(container);
        Map<String, String> values = new TreeMap<>();
        if (!client.exists()) {
            return values;
        }
        ListBlobsOptions options = new ListBlobsOptions().setDetails(new BlobListDetails().setRetrieveMetadata(true));
        for (BlobItem blob : client.listBlobs(options, null)) {
            String marker = "/" + kind + "/";
            int at = blob.getName().lastIndexOf(marker);
            if (at >= 0 && blob.getMetadata() != null && blob.getMetadata().get(key) != null) {
                values.put(
                        blob.getName().substring(at + marker.length()),
                        blob.getMetadata().get(key));
            }
        }
        return values;
    }

    /** One event as read back from a hub. */
    public record Received(String partitionId, EventData data) {
        public String body() {
            return data.getBodyAsString();
        }
    }

    /**
     * Reads the hub from the beginning with the {@code $Default} group on every partition for {@code window} and
     * returns the events whose body contains {@code token}, in partition order.
     */
    public static List<Received> read(String hub, String token, Duration window) {
        try (EventHubConsumerClient consumer = new EventHubClientBuilder()
                .connectionString(connectionString(), hub)
                .consumerGroup("$Default")
                .buildConsumerClient()) {
            List<Received> found = new ArrayList<>();
            for (String partition : consumer.getPartitionIds()) {
                for (PartitionEvent event :
                        consumer.receiveFromPartition(partition, 1000, EventPosition.earliest(), window)) {
                    if (event.getData().getBodyAsString().contains(token)) {
                        found.add(new Received(partition, event.getData()));
                    }
                }
            }
            return found;
        }
    }

    /** Waits until {@code count} events with the token are in the hub, then returns them. */
    public static List<Received> awaitEvents(String hub, String token, int count) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        List<Received> found = List.of();
        while (System.nanoTime() < deadline) {
            found = read(hub, token, Duration.ofSeconds(3));
            if (found.size() >= count) {
                return found;
            }
        }
        throw new AssertionError(
                "expected " + count + " event(s) with '" + token + "' in " + hub + ", found " + found.size());
    }

    /** The blob container with the checkpoints of a test, in Azurite. */
    public static BlobContainerClient checkpointContainer(String name) {
        return new BlobContainerClientBuilder()
                .connectionString(storageConnectionString())
                .containerName(name)
                .buildClient();
    }

    /** The checkpoint blobs (not the ownership blobs) of a container. */
    public static long checkpointBlobs(String container) {
        BlobContainerClient client = checkpointContainer(container);
        if (!client.exists()) {
            return 0;
        }
        return client.listBlobs().stream()
                .filter(blob -> blob.getName().contains("/checkpoint/"))
                .count();
    }
}
