/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import com.azure.core.amqp.AmqpRetryOptions;
import com.azure.messaging.servicebus.ServiceBusClientBuilder;
import com.azure.messaging.servicebus.ServiceBusMessage;
import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import com.azure.messaging.servicebus.ServiceBusReceiverClient;
import com.azure.messaging.servicebus.ServiceBusSenderClient;
import com.azure.messaging.servicebus.ServiceBusSessionReceiverClient;
import com.azure.messaging.servicebus.models.ServiceBusReceiveMode;
import com.azure.messaging.servicebus.models.SubQueue;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.testcontainers.azure.ServiceBusEmulatorContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One Service Bus emulator per test JVM (Testcontainers: the emulator and the SQL Server it stores in, started on first
 * use and removed by Ryuk when the JVM ends), with helpers to send and receive independent of the code under test.
 *
 * <p>The emulator has no management API: every queue, topic and subscription a test uses is declared here and exists
 * from the start. Each test uses its own entities so that tests do not see each other's messages, except where a test
 * leaves its entity empty (asserted) and a later one reuses it: the emulator accepts at most 50 queues and topics.
 */
public final class EmulatorSupport {

    /** Queues with {@code MaxDeliveryCount} 3 and a lock of 10 seconds. */
    public static final List<String> QUEUES = List.of(
            "send-after-commit",
            "send-rollback",
            "send-immediate",
            "send-delegate",
            "send-unreachable",
            "send-props",
            "shutdown-target",
            "shutdown-in",
            "slowstart-target",
            "lifecycle",
            "stopstart-0",
            "stopstart-1",
            "stopstart-2",
            "in-start",
            "in-start-text",
            "in-correlate",
            "in-correlate-nostart",
            "in-startmsg",
            "in-retry",
            "in-poison-dlq",
            "in-poison-drop",
            "in-poison-abandon",
            "in-var-2000",
            "in-var-2001",
            "send-body-limit",
            "in-missing-key",
            "in-engine-failure",
            "in-long-key",
            "in-long-corr",
            "in-body-cap",
            "in-backoff-stop",
            "in-error",
            "in-prefetch-stop",
            "in-lock-lost",
            "send-close-flush",
            "send-close-cutoff",
            "send-late-batch",
            "in-sneaky",
            "in-interrupt",
            "in-stop-parallel",
            "in-stop-concurrency",
            "in-stop-interrupted",
            "in-stop-stuck");

    /** Queues that require sessions. */
    public static final List<String> SESSION_QUEUES =
            List.of("send-session", "in-session", "send-session-order", "in-session-order", "in-session-stop");

    /** Topics; each has the subscription {@code <topic>-sub}. */
    public static final List<String> TOPICS = List.of("send-topic", "in-topic");

    // The SQL Server JDBC driver logs every attempt of the Testcontainers start-up check at WARNING while the database
    // starts; a strong reference keeps the level set.
    private static final java.util.logging.Logger JDBC_LOG =
            java.util.logging.Logger.getLogger("com.microsoft.sqlserver.jdbc");

    static {
        JDBC_LOG.setLevel(java.util.logging.Level.SEVERE);
    }

    private static ServiceBusEmulatorContainer emulator;

    private EmulatorSupport() {}

    private static String config() {
        StringBuilder entities = new StringBuilder();
        for (String queue : QUEUES) {
            entities.append(queueJson(queue, false)).append(',');
        }
        for (String queue : SESSION_QUEUES) {
            entities.append(queueJson(queue, true)).append(',');
        }
        String queues = entities.substring(0, entities.length() - 1);
        String topics = TOPICS.stream()
                .map(topic -> "{\"Name\":\"" + topic + "\",\"Properties\":{\"DefaultMessageTimeToLive\":\"PT1H\","
                        + "\"DuplicateDetectionHistoryTimeWindow\":\"PT20S\",\"RequiresDuplicateDetection\":false},"
                        + "\"Subscriptions\":[{\"Name\":\"" + topic + "-sub\",\"Properties\":{"
                        + "\"DeadLetteringOnMessageExpiration\":false,\"DefaultMessageTimeToLive\":\"PT1H\","
                        + "\"LockDuration\":\"PT10S\",\"MaxDeliveryCount\":3,\"ForwardDeadLetteredMessagesTo\":\"\","
                        + "\"ForwardTo\":\"\",\"RequiresSession\":false},\"Rules\":[]}]}")
                .collect(Collectors.joining(","));
        return "{\"UserConfig\":{\"Namespaces\":[{\"Name\":\"sbemulatorns\",\"Queues\":[" + queues + "],\"Topics\":["
                + topics + "]}],\"Logging\":{\"Type\":\"File\"}}}";
    }

    private static String queueJson(String queue, boolean session) {
        return "{\"Name\":\"" + queue + "\",\"Properties\":{\"DeadLetteringOnMessageExpiration\":false,"
                + "\"DefaultMessageTimeToLive\":\"PT1H\",\"DuplicateDetectionHistoryTimeWindow\":\"PT20S\","
                + "\"ForwardDeadLetteredMessagesTo\":\"\",\"ForwardTo\":\"\",\"LockDuration\":\"PT10S\","
                + "\"MaxDeliveryCount\":3,\"RequiresDuplicateDetection\":false,\"RequiresSession\":" + session + "}}";
    }

    public static synchronized void ensureStarted() {
        if (emulator == null) {
            Network network = Network.newNetwork();
            // Azure SQL Edge is the arm64 build of SQL Server, which the emulator accepts as its store; SQL Server
            // itself runs on amd64 only (CI)
            String arch = System.getProperty("os.arch");
            boolean arm = arch.equals("aarch64") || arch.equals("arm64");
            DockerImageName sql = arm
                    ? DockerImageName.parse("mcr.microsoft.com/azure-sql-edge:latest")
                            .asCompatibleSubstituteFor("mcr.microsoft.com/mssql/server")
                    : DockerImageName.parse("mcr.microsoft.com/mssql/server:2022-latest");
            MSSQLServerContainer sqlServer = new MSSQLServerContainer(sql)
                    .acceptLicense()
                    .withNetwork(network)
                    .withNetworkAliases("sqlserver");
            ServiceBusEmulatorContainer container = new ServiceBusEmulatorContainer(
                            DockerImageName.parse("mcr.microsoft.com/azure-messaging/servicebus-emulator:1.1.2"))
                    .acceptLicense()
                    .withNetwork(network)
                    .withConfig(Transferable.of(config()))
                    .withMsSqlServerContainer(sqlServer);
            container.start();
            emulator = container;
        }
    }

    public static String connectionString() {
        ensureStarted();
        return emulator.getConnectionString();
    }

    /** A connection configuration pointing at the emulator. */
    public static AzureConnectionConfig connectionConfig() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(connectionString());
        config.setEmulator(true);
        config.setSendTimeout(Duration.ofSeconds(15));
        return config;
    }

    /** A connection configuration that reaches the emulator through a local port (a proxy). */
    public static AzureConnectionConfig connectionConfigVia(int port) {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setConnectionString(
                "Endpoint=sb://localhost:" + port
                        + ";SharedAccessKeyName=RootManageSharedAccessKey;SharedAccessKey=SAS_KEY_VALUE;UseDevelopmentEmulator=true;");
        config.setEmulator(true);
        config.setSendTimeout(Duration.ofSeconds(5));
        config.setMaxRetries(0);
        return config;
    }

    /** The host port the emulator's AMQP port is mapped to. */
    public static int amqpPort() {
        ensureStarted();
        return emulator.getMappedPort(5672);
    }

    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static ServiceBusClientBuilder builder() {
        return new ServiceBusClientBuilder().connectionString(connectionString());
    }

    /** Sends through an independent client, bypassing the connector. */
    public static void sendToQueue(String queue, String body, Map<String, Object> properties, String sessionId) {
        try (ServiceBusSenderClient sender = builder().sender().queueName(queue).buildClient()) {
            sender.sendMessage(message(body, properties, sessionId));
        }
    }

    public static void sendToQueue(String queue, String body) {
        sendToQueue(queue, body, Map.of(), null);
    }

    public static void sendToTopic(String topic, String body) {
        try (ServiceBusSenderClient sender = builder().sender().topicName(topic).buildClient()) {
            sender.sendMessage(message(body, Map.of(), null));
        }
    }

    private static ServiceBusMessage message(String body, Map<String, Object> properties, String sessionId) {
        ServiceBusMessage message = new ServiceBusMessage(body);
        message.setMessageId(UUID.randomUUID().toString());
        properties.forEach((k, v) -> message.getApplicationProperties().put(k, v));
        if (sessionId != null) {
            message.setSessionId(sessionId);
        }
        return message;
    }

    /**
     * Receives (and completes) messages from a queue until {@code count} arrived or the timeout elapsed.
     *
     * @return the messages that arrived, possibly fewer than {@code count}
     */
    public static List<ServiceBusReceivedMessage> receiveFromQueue(
            String queue, SubQueue subQueue, int count, Duration timeout) {
        ServiceBusClientBuilder.ServiceBusReceiverClientBuilder receiver = builder()
                .receiver()
                .queueName(queue)
                .subQueue(subQueue)
                .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                .disableAutoComplete();
        return drain(receiver.buildClient(), count, timeout);
    }

    public static List<ServiceBusReceivedMessage> receiveFromQueue(String queue, int count, Duration timeout) {
        return receiveFromQueue(queue, SubQueue.NONE, count, timeout);
    }

    public static List<ServiceBusReceivedMessage> receiveFromSubscription(
            String topic, String subscription, int count, Duration timeout) {
        return drain(
                builder()
                        .receiver()
                        .topicName(topic)
                        .subscriptionName(subscription)
                        .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                        .disableAutoComplete()
                        .buildClient(),
                count,
                timeout);
    }

    /**
     * Accepts the next session of a session queue that is not locked by another receiver, waiting up to the timeout,
     * and receives (and completes) up to {@code count} of its messages within the same timeout.
     *
     * @return the messages that arrived, empty when no session became available
     */
    public static List<ServiceBusReceivedMessage> receiveFromSessionQueue(String queue, int count, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        try (ServiceBusSessionReceiverClient sessions = builder()
                .retryOptions(new AmqpRetryOptions().setMaxRetries(0).setTryTimeout(timeout))
                .sessionReceiver()
                .queueName(queue)
                .receiveMode(ServiceBusReceiveMode.PEEK_LOCK)
                .disableAutoComplete()
                .buildClient()) {
            ServiceBusReceiverClient receiver;
            try {
                receiver = sessions.acceptNextSession();
            } catch (com.azure.messaging.servicebus.ServiceBusException e) {
                if (e.getReason() == com.azure.messaging.servicebus.ServiceBusFailureReason.SERVICE_TIMEOUT) {
                    return List.of();
                }
                throw e;
            }
            return drain(receiver, count, Duration.ofNanos(Math.max(1, deadline - System.nanoTime())));
        }
    }

    private static List<ServiceBusReceivedMessage> drain(
            ServiceBusReceiverClient receiver, int count, Duration timeout) {
        List<ServiceBusReceivedMessage> messages = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        try (receiver) {
            while (messages.size() < count && System.nanoTime() < deadline) {
                for (ServiceBusReceivedMessage message :
                        receiver.receiveMessages(count - messages.size(), Duration.ofSeconds(2))) {
                    try {
                        receiver.complete(message);
                    } catch (com.azure.messaging.servicebus.ServiceBusException e) {
                        // the emulator sometimes closes the receive link before it acknowledges the completion; the
                        // message was received, which is what the tests look at (it comes back after its lock)
                        System.err.println("EmulatorSupport: completing a received message failed: " + e.getReason());
                    }
                    messages.add(message);
                }
            }
        }
        return messages;
    }

    /** Whether nothing arrives on the queue within the time. */
    public static boolean queueStaysEmpty(String queue, Duration time) {
        return receiveFromQueue(queue, 1, time).isEmpty();
    }
}
