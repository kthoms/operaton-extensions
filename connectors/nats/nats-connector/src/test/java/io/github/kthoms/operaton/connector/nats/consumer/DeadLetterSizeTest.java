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
package io.github.kthoms.operaton.connector.nats.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import io.nats.client.Connection;
import io.nats.client.JetStreamManagement;
import io.nats.client.Message;
import io.nats.client.Nats;
import io.nats.client.api.StreamConfiguration;
import io.nats.client.impl.Headers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/**
 * A poison message close to the server's {@code max_payload}: the dead letter (original body, headers and the Dlt
 * headers) would be refused by the server and the message negatively acknowledged forever. The copy is shrunk to fit,
 * and a message whose body alone does not fit is terminated with an ERROR log.
 */
class DeadLetterSizeTest {

    private static final int MAX_PAYLOAD = 4096;

    private static GenericContainer<?> container;
    private static Connection client;
    private static NatsServer server;

    @BeforeAll
    static void start() throws Exception {
        container = new GenericContainer<>(DockerImageName.parse("nats:2.12.15-alpine"))
                // the server has no command-line flag for max_payload: a configuration file
                .withCopyToContainer(
                        org.testcontainers.images.builder.Transferable.of(
                                "jetstream: enabled\nmax_payload: " + MAX_PAYLOAD + "\n"),
                        "/etc/nats-small.conf")
                .withCommand("-c", "/etc/nats-small.conf")
                .withExposedPorts(4222)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
        container.start();
        String url = "nats://" + container.getHost() + ":" + container.getMappedPort(4222);
        client = Nats.connect(url);
        server = new NatsServer(
                ServerConfig.builder("small")
                        .url(url)
                        .recoveryInterval(Duration.ofMillis(300))
                        .build(),
                DeliveryFailureHandler.logging());
    }

    @AfterAll
    static void stop() throws Exception {
        server.close();
        client.close();
        container.stop();
    }

    private record Names(String stream, String subject, String dlqStream, String dlqSubject) {}

    private static Names streams(String id) throws Exception {
        return streams(id, -1);
    }

    private static Names streams(String id, int dlqMaxMessageSize) throws Exception {
        JetStreamManagement jsm = client.jetStreamManagement();
        Names names = new Names("IN" + id, "in." + id, "DLQ" + id, "dlq." + id);
        jsm.addStream(StreamConfiguration.builder()
                .name(names.stream())
                .subjects(names.subject())
                .build());
        jsm.addStream(StreamConfiguration.builder()
                .name(names.dlqStream())
                .maximumMessageSize(dlqMaxMessageSize)
                .subjects(names.dlqSubject())
                .build());
        return names;
    }

    private static NatsProcessConsumer consumer(Names n) {
        return consumer(n, "size-" + n.stream());
    }

    private static NatsProcessConsumer consumer(Names n, String subscriptionName) {
        RuntimeService runtime = (RuntimeService) java.lang.reflect.Proxy.newProxyInstance(
                DeadLetterSizeTest.class.getClassLoader(), new Class<?>[] {RuntimeService.class}, (p, m, a) -> null);
        return NatsProcessConsumer.create(
                NatsSubscription.builder(subscriptionName).stream(n.stream())
                        .durable("engine")
                        .filterSubject(n.subject())
                        .startProcess("p")
                        .businessKey("$.orderId")
                        .deadLetterSubject(n.dlqSubject())
                        .ackWait(Duration.ofSeconds(5))
                        .initialBackoff(Duration.ofMillis(100))
                        .maxBackoff(Duration.ofMillis(200))
                        .build(),
                server,
                runtime,
                Duration.ofSeconds(5));
    }

    private static void publish(Names n, int bodyBytes, Headers headers) throws Exception {
        // not JSON: poison at decoding
        byte[] body = "x".repeat(bodyBytes).getBytes(StandardCharsets.UTF_8);
        client.jetStream().publish(n.subject(), headers, body);
    }

    private static long dlqCount(Names n) throws Exception {
        return client.jetStreamManagement()
                .getStreamInfo(n.dlqStream())
                .getStreamState()
                .getMsgCount();
    }

    private static long ackFloor(Names n) throws Exception {
        return client.jetStreamManagement()
                .getConsumerInfo(n.stream(), "engine")
                .getAckFloor()
                .getStreamSequence();
    }

    @Test
    void aDeadLetterThatIsTooLargeWithItsOriginalHeadersIsCopiedWithoutThem() throws Exception {
        Names n = streams("A");
        try (NatsProcessConsumer consumer = consumer(n)) {
            consumer.start();
            publish(n, 3000, new Headers().add("X-Big", "v".repeat(900)));

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(dlqCount(n)).isEqualTo(1));
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(ackFloor(n)).isEqualTo(1));
        }
        {
            var sub = client.jetStream()
                    .subscribe(
                            n.dlqSubject(),
                            io.nats.client.PullSubscribeOptions.builder().stream(n.dlqStream())
                                    .configuration(io.nats.client.api.ConsumerConfiguration.builder()
                                            .ackPolicy(io.nats.client.api.AckPolicy.None)
                                            .build())
                                    .build());
            List<Message> messages = sub.fetch(1, Duration.ofSeconds(3));
            assertThat(messages).hasSize(1);
            assertThat(messages.get(0).getData()).hasSize(3000);
            assertThat(messages.get(0).getHeaders().containsKey("X-Big")).isFalse();
            assertThat(messages.get(0).getHeaders().getFirst(NatsProcessConsumer.DLT_TRUNCATED))
                    .isEqualTo("headers");
            assertThat(messages.get(0).getHeaders().containsKey(NatsProcessConsumer.DLT_REASON))
                    .isTrue();
        }
    }

    @Test
    void aMessageWhoseBodyAloneLeavesNoRoomForADeadLetterIsTerminatedNotNakedForever() throws Exception {
        Names n = streams("B");
        try (NatsProcessConsumer consumer = consumer(n)) {
            consumer.start();
            publish(n, MAX_PAYLOAD - 100, null);

            // terminated: not pending, never redelivered, and nothing was dead-lettered
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                var info = client.jetStreamManagement().getConsumerInfo(n.stream(), "engine");
                assertThat(info.getNumAckPending()).isZero();
                assertThat(info.getAckFloor().getStreamSequence()).isEqualTo(1);
            });
            assertThat(dlqCount(n)).isZero();
            await().during(Duration.ofSeconds(2))
                    .atMost(Duration.ofSeconds(4))
                    .untilAsserted(() -> assertThat(client.jetStreamManagement()
                                    .getConsumerInfo(n.stream(), "engine")
                                    .getDelivered()
                                    .getConsumerSequence())
                            .isEqualTo(1));
        }
    }

    private static List<Message> dlq(Names n) throws Exception {
        var sub = client.jetStream()
                .subscribe(
                        n.dlqSubject(),
                        io.nats.client.PullSubscribeOptions.builder().stream(n.dlqStream())
                                .configuration(io.nats.client.api.ConsumerConfiguration.builder()
                                        .ackPolicy(io.nats.client.api.AckPolicy.None)
                                        .build())
                                .build());
        return sub.fetch(5, Duration.ofSeconds(3));
    }

    /** Dropping the original headers is not enough: the long Dlt values are shortened too, and it is marked. */
    @Test
    void aDeadLetterAtTheBoundaryIsShortenedWhenDroppingTheOriginalsIsNotEnough() throws Exception {
        Names n = streams("C");
        try (NatsProcessConsumer consumer = consumer(n, "long-name-" + "n".repeat(300))) {
            consumer.start();
            publish(n, 3000, null);

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(dlqCount(n)).isEqualTo(1));
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(ackFloor(n)).isEqualTo(1));
        }
        Message letter = dlq(n).get(0);
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_TRUNCATED))
                .isEqualTo("values");
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_SUBSCRIPTION))
                .hasSize(128);
    }

    /** The dead-letter stream's own max_msg_size refuses the copy: shrunk by error code, then terminated. */
    @Test
    void aDeadLetterStreamWithASmallMaxMsgSizeGetsAShrunkCopyOrTheMessageIsTerminated() throws Exception {
        Names small = streams("D", 1500);
        try (NatsProcessConsumer consumer = consumer(small)) {
            consumer.start();
            publish(small, 800, new Headers().add("X-Big", "v".repeat(900)));

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(dlqCount(small)).isEqualTo(1));
            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(ackFloor(small)).isEqualTo(1));
        }
        Message letter = dlq(small).get(0);
        assertThat(letter.getHeaders().containsKey("X-Big")).isFalse();
        assertThat(letter.getHeaders().getFirst(NatsProcessConsumer.DLT_TRUNCATED))
                .isEqualTo("headers");

        Names tiny = streams("E", 300);
        try (NatsProcessConsumer consumer = consumer(tiny)) {
            consumer.start();
            publish(tiny, 1000, null);

            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                var info = client.jetStreamManagement().getConsumerInfo(tiny.stream(), "engine");
                assertThat(info.getNumAckPending()).isZero();
                assertThat(info.getAckFloor().getStreamSequence()).isEqualTo(1);
            });
            assertThat(dlqCount(tiny)).isZero();
            assertThat(client.jetStreamManagement()
                            .getConsumerInfo(tiny.stream(), "engine")
                            .getDelivered()
                            .getConsumerSequence())
                    .as("terminated, not redelivered")
                    .isEqualTo(1);
        }
    }
}
