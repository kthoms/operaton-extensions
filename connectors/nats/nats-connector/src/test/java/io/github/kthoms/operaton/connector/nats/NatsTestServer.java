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
package io.github.kthoms.operaton.connector.nats;

import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.Connection;
import io.nats.client.JetStream;
import io.nats.client.JetStreamApiException;
import io.nats.client.JetStreamManagement;
import io.nats.client.JetStreamSubscription;
import io.nats.client.Message;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.PullSubscribeOptions;
import io.nats.client.api.ConsumerConfiguration;
import io.nats.client.api.StreamConfiguration;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** One real NATS server with JetStream per test JVM, started on first use, plus helpers to talk to it. */
public final class NatsTestServer {

    public static final String IMAGE = "nats:2.12.15-alpine";

    private static final GenericContainer<?> CONTAINER = new GenericContainer<>(DockerImageName.parse(IMAGE))
            .withCommand("-js")
            .withExposedPorts(4222)
            .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));

    static {
        CONTAINER.start();
    }

    private static final Connection CLIENT = connect(url());

    private NatsTestServer() {}

    public static String url() {
        return "nats://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(4222);
    }

    public static ServerConfig config(String name) {
        return ServerConfig.builder(name)
                .url(url())
                .recoveryInterval(Duration.ofMillis(500))
                .build();
    }

    /** A connection of the test itself, independent of the one under test. */
    public static Connection client() {
        return CLIENT;
    }

    public static Connection connect(String url) {
        try {
            return Nats.connect(
                    new Options.Builder().server(url).maxReconnects(-1).build());
        } catch (IOException e) {
            throw new IllegalStateException("cannot connect to " + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** Creates a stream with the given subjects and returns its name (upper case, unique). */
    public static String createStream(String prefix, String... subjects) {
        String name = unique(prefix).toUpperCase(java.util.Locale.ROOT).replace('-', '_');
        try {
            management()
                    .addStream(StreamConfiguration.builder()
                            .name(name)
                            .subjects(subjects)
                            .build());
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException("cannot create stream " + name, e);
        }
        return name;
    }

    public static JetStreamManagement management() {
        try {
            return CLIENT.jetStreamManagement();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static JetStream jetStream() {
        try {
            return CLIENT.jetStream();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Publishes a text message with JetStream. */
    public static void publish(String subject, String body) {
        try {
            jetStream().publish(subject, body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException("cannot publish to " + subject, e);
        }
    }

    /** The number of messages a stream holds. */
    public static long messages(String stream) {
        try {
            return management().getStreamInfo(stream).getStreamState().getMsgCount();
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads, without consuming from any application consumer, every message of a stream matching the subject. */
    public static List<Message> read(String stream, String subject, Duration wait) {
        String reader = unique("reader");
        try {
            JetStreamSubscription subscription = jetStream()
                    .subscribe(
                            subject,
                            PullSubscribeOptions.builder().stream(stream)
                                    .configuration(ConsumerConfiguration.builder()
                                            .name(reader)
                                            .inactiveThreshold(Duration.ofSeconds(30))
                                            .ackPolicy(io.nats.client.api.AckPolicy.None)
                                            .build())
                                    .build());
            List<Message> messages = new ArrayList<>();
            long deadline = System.nanoTime() + wait.toNanos();
            while (System.nanoTime() < deadline) {
                List<Message> batch = subscription.fetch(100, Duration.ofMillis(500));
                if (batch.isEmpty() && !messages.isEmpty()) {
                    break;
                }
                messages.addAll(batch);
            }
            subscription.unsubscribe();
            return messages;
        } catch (IOException | JetStreamApiException e) {
            throw new IllegalStateException("cannot read stream " + stream, e);
        }
    }
}
