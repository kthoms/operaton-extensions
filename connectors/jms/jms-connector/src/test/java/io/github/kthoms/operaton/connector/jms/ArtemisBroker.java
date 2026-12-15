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
package io.github.kthoms.operaton.connector.jms;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import jakarta.jms.BytesMessage;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSConsumer;
import jakarta.jms.JMSContext;
import jakarta.jms.JMSException;
import jakarta.jms.JMSRuntimeException;
import jakarta.jms.Message;
import jakarta.jms.Queue;
import jakarta.jms.QueueBrowser;
import jakarta.jms.TemporaryQueue;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.activemq.artemis.api.jms.ActiveMQJMSClient;
import org.apache.activemq.artemis.api.jms.management.JMSManagementHelper;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.testcontainers.activemq.ArtemisContainer;

/** One real ActiveMQ Artemis broker per test JVM, started on first use, plus helpers to talk to it. */
public final class ArtemisBroker {

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ArtemisBroker.class);

    private static final ArtemisContainer CONTAINER = new ArtemisContainer("apache/activemq-artemis:2.44.0");

    static {
        CONTAINER.start();
    }

    private static final ActiveMQConnectionFactory FACTORY =
            new ActiveMQConnectionFactory(CONTAINER.getBrokerUrl(), CONTAINER.getUser(), CONTAINER.getPassword());

    static {
        // allow every class, so that a call of ObjectMessage#getObject() would really deserialize
        FACTORY.setDeserializationAllowList("*");
    }

    private ArtemisBroker() {}

    /** A factory for the broker without credentials of its own. */
    public static ConnectionFactory factoryWithoutCredentials() {
        return new ActiveMQConnectionFactory(CONTAINER.getBrokerUrl());
    }

    /** The host and port of the broker's core protocol port as {@code host:port}. */
    public static String endpoint() {
        java.net.URI uri = java.net.URI.create(CONTAINER.getBrokerUrl());
        return uri.getHost() + ":" + uri.getPort();
    }

    public static String user() {
        return CONTAINER.getUser();
    }

    public static String password() {
        return CONTAINER.getPassword();
    }

    public static ConnectionFactory factory() {
        return FACTORY;
    }

    public static BrokerConfig config(String name) {
        return BrokerConfig.builder(name, FACTORY)
                .recoveryInterval(Duration.ofMillis(500))
                .build();
    }

    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Sends a text message to a queue with the given properties. */
    public static void send(String queue, String body, Map<String, Object> properties) {
        try (JMSContext context = FACTORY.createContext()) {
            TextMessage message = context.createTextMessage(body);
            for (Map.Entry<String, Object> property : properties.entrySet()) {
                message.setObjectProperty(property.getKey(), property.getValue());
            }
            context.createProducer().send(context.createQueue(queue), message);
        } catch (JMSException e) {
            throw new IllegalStateException("cannot send to " + queue, e);
        }
    }

    public static void send(String queue, String body) {
        send(queue, body, Map.of());
    }

    /** A message read from a destination. */
    public record Received(Message message, String body) {
        public String property(String name) {
            try {
                Object value = message.getObjectProperty(name);
                return value == null ? null : value.toString();
            } catch (JMSException e) {
                throw new IllegalStateException(e);
            }
        }

        public Object rawProperty(String name) {
            try {
                return message.getObjectProperty(name);
            } catch (JMSException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Reads (and consumes) the messages of a queue, polling until the duration has passed. */
    public static List<Received> read(String queue, Duration wait) {
        List<Received> messages = new ArrayList<>();
        long deadline = System.nanoTime() + wait.toNanos();
        try (JMSContext context = FACTORY.createContext();
                JMSConsumer consumer = context.createConsumer(context.createQueue(queue))) {
            do {
                Message message = consumer.receive(100);
                if (message != null) {
                    messages.add(new Received(message, bodyOf(message)));
                }
            } while (System.nanoTime() < deadline);
        } catch (JMSException e) {
            throw new IllegalStateException("cannot read " + queue, e);
        }
        return messages;
    }

    private static String bodyOf(Message message) throws JMSException {
        if (message instanceof TextMessage text) {
            return text.getText();
        }
        if (message instanceof BytesMessage bytes) {
            byte[] content = new byte[(int) bytes.getBodyLength()];
            bytes.readBytes(content);
            return new String(content, java.nio.charset.StandardCharsets.UTF_8);
        }
        return null;
    }

    /**
     * Closes every connection of the test user on the broker, as a network failure or a broker restart would. The
     * management connection is among them: its reply is not awaited.
     */
    public static void dropAllConnections() {
        try (JMSContext context = FACTORY.createContext()) {
            Message request = context.createMessage();
            JMSManagementHelper.putOperationInvocation(
                    request, "broker", "closeConnectionsForUser", CONTAINER.getUser());
            context.createProducer().send(ActiveMQJMSClient.createQueue("activemq.management"), request);
        } catch (JMSException | JMSRuntimeException e) {
            // the broker closes the connection this very request came in on: expected, the operation has run
            LOG.debug("management connection closed while dropping all connections: {}", e.toString());
        }
    }

    /**
     * Limits an address to {@code maxSizeBytes} and makes the broker refuse (not block, not page) what exceeds it,
     * so that a send to it fails with a {@code ResourceAllocationRuntimeException}.
     */
    public static void limitAddress(String address, long maxSizeBytes) {
        String settings = "{\"maxSizeBytes\":%d,\"pageSizeBytes\":%d,\"addressFullMessagePolicy\":\"FAIL\"}"
                .formatted(maxSizeBytes, maxSizeBytes / 2);
        try (JMSContext context = FACTORY.createContext()) {
            Message request = context.createMessage();
            JMSManagementHelper.putOperationInvocation(request, "broker", "addAddressSettings", address, settings);
            TemporaryQueue replies = context.createTemporaryQueue();
            request.setJMSReplyTo(replies);
            context.createProducer().send(ActiveMQJMSClient.createQueue("activemq.management"), request);
            Message reply = context.createConsumer(replies).receive(10_000);
            if (reply == null || !JMSManagementHelper.hasOperationSucceeded(reply)) {
                throw new IllegalStateException(
                        "cannot limit address " + address + ": " + (reply == null ? "no reply" : describe(reply)));
            }
        } catch (JMSException e) {
            throw new IllegalStateException("cannot limit address " + address, e);
        }
    }

    private static String describe(Message reply) {
        try {
            return String.valueOf(JMSManagementHelper.getResult(reply));
        } catch (Exception e) {
            return e.toString();
        }
    }

    /** Messages waiting in the queue (browsed, not consumed; messages delivered to a consumer are not counted). */
    public static int ready(String queue) {
        try (JMSContext context = FACTORY.createContext()) {
            Queue destination = context.createQueue(queue);
            try (QueueBrowser browser = context.createBrowser(destination)) {
                Enumeration<?> messages = browser.getEnumeration();
                return Collections.list(messages).size();
            }
        } catch (JMSException e) {
            throw new IllegalStateException("cannot inspect " + queue, e);
        }
    }
}
