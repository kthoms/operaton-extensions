/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.GetResponse;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import org.testcontainers.rabbitmq.RabbitMQContainer;

/** One real RabbitMQ broker (rabbitmq:4-management) per test JVM, started on first use, plus helpers to talk to it. */
public final class RabbitBroker {

    private static final RabbitMQContainer CONTAINER = new RabbitMQContainer("rabbitmq:4-management");

    static {
        CONTAINER.start();
    }

    private RabbitBroker() {}

    public static BrokerConfig config(String name) {
        return BrokerConfig.builder(name)
                .host(CONTAINER.getHost())
                .port(CONTAINER.getAmqpPort())
                .username(CONTAINER.getAdminUsername())
                .password(CONTAINER.getAdminPassword())
                .recoveryInterval(Duration.ofMillis(500))
                .build();
    }

    /** Closes every client connection from the broker's side; clients with automatic recovery reconnect. */
    public static void closeAllConnections() {
        try {
            var result = CONTAINER.execInContainer("rabbitmqctl", "close_all_connections", "test: simulated outage");
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("rabbitmqctl failed: " + result.getStderr());
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot run rabbitmqctl", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A plain client connection for tests. */
    public static Connection connect() {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(CONTAINER.getHost());
        factory.setPort(CONTAINER.getAmqpPort());
        factory.setUsername(CONTAINER.getAdminUsername());
        factory.setPassword(CONTAINER.getAdminPassword());
        try {
            return factory.newConnection("test-client");
        } catch (IOException | TimeoutException e) {
            throw new IllegalStateException("cannot connect to RabbitMQ", e);
        }
    }

    /** A unique name. */
    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Declares a durable queue with a unique name and returns the name. */
    public static String queue(String prefix) {
        return queue(prefix, null);
    }

    public static String queue(String prefix, Map<String, Object> arguments) {
        String name = unique(prefix);
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            channel.queueDeclare(name, true, false, false, arguments);
        } catch (IOException | TimeoutException e) {
            throw new IllegalStateException("cannot declare queue " + name, e);
        }
        return name;
    }

    /** Declares a durable topic exchange with a unique name, a queue bound to it with {@code #}, and returns both. */
    public static String[] exchangeWithQueue(String prefix) {
        String exchange = unique(prefix + "-x");
        String queue = unique(prefix + "-q");
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            channel.exchangeDeclare(exchange, "topic", true);
            channel.queueDeclare(queue, true, false, false, null);
            channel.queueBind(queue, exchange, "#");
        } catch (IOException | TimeoutException e) {
            throw new IllegalStateException("cannot declare topology", e);
        }
        return new String[] {exchange, queue};
    }

    public static void publish(String exchange, String routingKey, String body, Map<String, Object> headers) {
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            channel.confirmSelect();
            AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                    .headers(headers)
                    .deliveryMode(2)
                    .messageId("m-" + UUID.randomUUID())
                    .build();
            channel.basicPublish(exchange, routingKey, props, body.getBytes(StandardCharsets.UTF_8));
            channel.waitForConfirmsOrDie(10_000);
        } catch (IOException | TimeoutException | InterruptedException e) {
            throw new IllegalStateException("cannot publish to " + exchange + "/" + routingKey, e);
        }
    }

    public static void publishToQueue(String queue, String body) {
        publish("", queue, body, null);
    }

    /** A message read from a queue. */
    public record Received(String body, AMQP.BasicProperties properties, String exchange, String routingKey) {
        public String header(String name) {
            Object value = properties.getHeaders() == null
                    ? null
                    : properties.getHeaders().get(name);
            return value == null ? null : value.toString();
        }
    }

    /** Reads (and acknowledges) the messages of a queue, polling until the duration has passed. */
    public static List<Received> read(String queue, Duration wait) {
        List<Received> messages = new ArrayList<>();
        long deadline = System.nanoTime() + wait.toNanos();
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            do {
                GetResponse response = channel.basicGet(queue, true);
                if (response == null) {
                    Thread.sleep(50);
                } else {
                    messages.add(new Received(
                            new String(response.getBody(), StandardCharsets.UTF_8),
                            response.getProps(),
                            response.getEnvelope().getExchange(),
                            response.getEnvelope().getRoutingKey()));
                }
            } while (System.nanoTime() < deadline);
        } catch (IOException | TimeoutException e) {
            throw new IllegalStateException("cannot read " + queue, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return messages;
    }

    /**
     * Reads (and acknowledges) the messages of a queue until it held at least {@code count} (an after-commit publish
     * runs on the sender threads, after the command returned) or the time is up.
     */
    public static List<Received> await(String queue, int count, Duration timeout) {
        List<Received> messages = new ArrayList<>();
        long deadline = System.nanoTime() + timeout.toNanos();
        do {
            messages.addAll(read(queue, Duration.ofMillis(300)));
        } while (messages.size() < count && System.nanoTime() < deadline);
        return messages;
    }

    /** Ready (not unacknowledged) messages in the queue. */
    public static int ready(String queue) {
        try (Connection connection = connect();
                Channel channel = connection.createChannel()) {
            return channel.queueDeclarePassive(queue).getMessageCount();
        } catch (IOException | TimeoutException e) {
            throw new IllegalStateException("cannot inspect " + queue, e);
        }
    }
}
