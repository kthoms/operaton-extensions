/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pulsar.client.api.Message;
import org.apache.pulsar.client.api.MessageId;
import org.apache.pulsar.client.api.Producer;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.PulsarClientException;
import org.apache.pulsar.client.api.Reader;
import org.apache.pulsar.client.api.Schema;
import org.apache.pulsar.client.api.TypedMessageBuilder;
import org.testcontainers.pulsar.PulsarContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One real Pulsar standalone broker (apachepulsar/pulsar) per test class, started by {@link #start()} and stopped by
 * {@link #close()}, plus helpers to talk to it.
 */
public final class PulsarBroker implements AutoCloseable {

    static final String IMAGE = "apachepulsar/pulsar:4.0.8";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final PulsarContainer container;
    private final PulsarClient client;
    private final HttpClient http = HttpClient.newHttpClient();

    private PulsarBroker(PulsarContainer container, PulsarClient client) {
        this.container = container;
        this.client = client;
    }

    public static PulsarBroker start() {
        PulsarContainer container = new PulsarContainer(DockerImageName.parse(IMAGE))
                .withEnv("PULSAR_MEM", "-Xms256m -Xmx512m -XX:MaxDirectMemorySize=256m")
                .withTmpFs(Map.of("/pulsar/data", "rw"));
        container.start();
        try {
            PulsarClient client = PulsarClient.builder()
                    .serviceUrl(container.getPulsarBrokerUrl())
                    .build();
            return new PulsarBroker(container, client);
        } catch (PulsarClientException e) {
            container.stop();
            throw new IllegalStateException("cannot create a Pulsar client for " + container.getPulsarBrokerUrl(), e);
        }
    }

    public String serviceUrl() {
        return container.getPulsarBrokerUrl();
    }

    /** A shared client of the test, do not close. */
    public PulsarClient client() {
        return client;
    }

    /** A unique topic name; the broker creates the topic on first use. */
    public static String topic(String prefix) {
        return "persistent://public/default/" + prefix + "-"
                + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Sends a message and waits for the broker. */
    public void send(String topic, String key, String value, Map<String, String> properties) {
        try (Producer<byte[]> producer =
                client.newProducer(Schema.BYTES).topic(topic).create()) {
            TypedMessageBuilder<byte[]> message = producer.newMessage().value(value.getBytes(StandardCharsets.UTF_8));
            if (key != null) {
                message.key(key);
            }
            message.properties(properties).send();
        } catch (PulsarClientException e) {
            throw new IllegalStateException("cannot send to " + topic, e);
        }
    }

    /** Sends a message with raw payload bytes. */
    public void sendBytes(String topic, String key, byte[] payload) {
        try (Producer<byte[]> producer =
                client.newProducer(Schema.BYTES).topic(topic).create()) {
            producer.newMessage().key(key).value(payload).send();
        } catch (PulsarClientException e) {
            throw new IllegalStateException("cannot send to " + topic, e);
        }
    }

    public void send(String topic, String key, String value) {
        send(topic, key, value, Map.of());
    }

    /** Reads the topic from the beginning for the given time and returns what is there. */
    public List<Message<byte[]>> read(String topic, Duration wait) {
        List<Message<byte[]>> result = new ArrayList<>();
        try (Reader<byte[]> reader = client.newReader(Schema.BYTES)
                .topic(topic)
                .startMessageId(MessageId.earliest)
                .create()) {
            long deadline = System.nanoTime() + wait.toNanos();
            while (System.nanoTime() < deadline) {
                Message<byte[]> message = reader.readNext(200, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (message != null) {
                    result.add(message);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + topic, e);
        }
        return result;
    }

    public static String text(Message<byte[]> message) {
        return new String(message.getData(), StandardCharsets.UTF_8);
    }

    /**
     * The number of messages the subscription has not acknowledged yet (the broker's {@code msgBacklog}, which
     * includes delivered but unacknowledged messages); {@code null} when the subscription does not exist.
     */
    public Long backlog(String topic, String subscription) {
        String path = topic.replaceFirst("^persistent://", "");
        String encoded = path.substring(0, path.lastIndexOf('/') + 1)
                + URLEncoder.encode(path.substring(path.lastIndexOf('/') + 1), StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create(container.getHttpServiceUrl() + "/admin/v2/persistent/" + encoded + "/stats"))
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 404) {
                return null;
            }
            if (response.statusCode() != 200) {
                throw new IllegalStateException(
                        "stats of %s: HTTP %d %s".formatted(topic, response.statusCode(), response.body()));
            }
            JsonNode subscriptionStats =
                    JSON.readTree(response.body()).path("subscriptions").path(subscription);
            return subscriptionStats.isMissingNode()
                    ? null
                    : subscriptionStats.path("msgBacklog").asLong();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read the stats of " + topic, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted reading the stats of " + topic, e);
        }
    }

    @Override
    public void close() {
        try {
            client.close();
        } catch (PulsarClientException e) {
            throw new IllegalStateException("cannot close the Pulsar client", e);
        } finally {
            container.stop();
        }
    }
}
