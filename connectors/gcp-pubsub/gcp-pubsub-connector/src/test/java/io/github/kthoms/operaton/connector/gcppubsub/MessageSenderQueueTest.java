/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.pubsub.v1.PubsubMessage;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.MessageSender;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.PublishResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The per-key queue of {@link MessageSender}: the first publish of a key is held back in a proxy in front of the emulator
 * while the others queue behind it.
 */
class MessageSenderQueueTest {

    private static GcpConnectionRegistry registry(HoldingProxy proxy, int maxQueued) {
        return new GcpConnectionRegistry(
                Map.of("gcp", proxy.connectionConfig(maxQueued)), null, DeliveryFailureHandler.logging());
    }

    private static OutboundMessage message(String topic, String body) {
        return new OutboundMessage(topic, body, Map.of(), "key");
    }

    private static Throwable failureOf(CompletableFuture<PublishResult> future) throws Exception {
        try {
            future.get(60, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    private static final class Capture implements AutoCloseable {
        final ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MessageSender.class);
        final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        Capture() {
            appender.start();
            logger.addAppender(appender);
        }

        List<ILoggingEvent> events() {
            return new ArrayList<>(appender.list);
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }

    /** Warms the publisher up (connected through the proxy) and returns the full topic name. */
    private static String warmUp(GcpConnectionRegistry registry, String topic) {
        GcpConnection connection = registry.connection("gcp");
        String full = connection.topic(topic).toString();
        assertThat(registry.sender()
                        .sendNow(connection, new OutboundMessage(full, "warmup", Map.of(), "key"))
                        .messageId())
                .isNotBlank();
        return full;
    }

    @Test
    void closingTheConnectionWhileAKeyedPublishFailsFailsEveryQueuedMessageLoudly() throws Exception {
        String topic = EmulatorSupport.createTopic("closefail");
        try (HoldingProxy proxy = new HoldingProxy();
                Capture capture = new Capture()) {
            GcpConnectionRegistry registry = registry(proxy, 1000);
            GcpConnection connection = registry.connection("gcp");
            String full = warmUp(registry, topic);
            EmulatorSupport.deleteTopic(topic);

            proxy.hold.set(true);
            List<CompletableFuture<PublishResult>> futures = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                futures.add(registry.sender().sendAsync(connection, message(full, "m" + i)));
                Thread.sleep(30);
            }
            Thread closer = new Thread(registry::close, "test-closer");
            closer.start();
            // the publisher is shutting down while its first message is still in flight
            Thread.sleep(700);
            proxy.hold.set(false);

            assertThat(failureOf(futures.get(0))).isInstanceOf(GcpDeliveryException.class);
            assertThat(failureOf(futures.get(0)).getMessage()).contains("NOT_FOUND");
            for (int i = 1; i < futures.size(); i++) {
                Throwable failure = failureOf(futures.get(i));
                assertThat(failure).as("message " + i).isInstanceOf(GcpDeliveryException.class);
                assertThat(failure.getMessage())
                        .contains(full)
                        .contains("'gcp'")
                        .contains("connection closed before the message was sent")
                        .doesNotContain("m" + i);
            }
            closer.join(30_000);
            assertThat(closer.isAlive()).isFalse();
            assertThat(capture.events()).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.ERROR);
                assertThat(event.getFormattedMessage())
                        .contains("4 messages")
                        .contains(full)
                        .contains("'gcp'")
                        .contains("NOT sent");
            });
        }
    }

    @Test
    void tenThousandQueuedMessagesAllGetAnOutcomeWhenTheConnectionCloses() throws Exception {
        String topic = EmulatorSupport.createTopic("closemany");
        try (HoldingProxy proxy = new HoldingProxy();
                Capture capture = new Capture()) {
            GcpConnectionRegistry registry = registry(proxy, 20_000);
            GcpConnection connection = registry.connection("gcp");
            String full = warmUp(registry, topic);

            proxy.hold.set(true);
            List<CompletableFuture<PublishResult>> futures = new ArrayList<>();
            for (int i = 0; i < 10_001; i++) {
                futures.add(registry.sender().sendAsync(connection, message(full, "m" + i)));
            }
            Thread closer = new Thread(registry::close, "test-closer");
            closer.start();
            Thread.sleep(700);
            proxy.hold.set(false);

            int sent = 0;
            int closed = 0;
            for (CompletableFuture<PublishResult> future : futures) {
                Throwable failure = failureOf(future);
                if (failure == null) {
                    sent++;
                } else {
                    assertThat(failure.getMessage()).contains("connection closed before the message was sent");
                    closed++;
                }
            }
            closer.join(60_000);
            // one ERROR line with the count and one stack trace for the whole drain
            assertThat(capture.events())
                    .filteredOn(e -> e.getLevel() == Level.ERROR)
                    .singleElement()
                    .satisfies(e -> {
                        assertThat(e.getFormattedMessage()).contains("9999 messages");
                        assertThat(e.getThrowableProxy()).isNotNull();
                    });
            // exactly the message that was in flight is sent; the next one is refused by the shut-down publisher and
            // the
            // 9999 behind it are drained with it, each once
            assertThat(sent).isEqualTo(1);
            assertThat(closed).isEqualTo(10_000);
        }
    }

    @Test
    void aFullQueueFailsTheMessageAtOnce() throws Exception {
        String topic = EmulatorSupport.createTopic("queuefull");
        try (HoldingProxy proxy = new HoldingProxy()) {
            GcpConnectionRegistry registry = registry(proxy, 3);
            GcpConnection connection = registry.connection("gcp");
            String full = warmUp(registry, topic);

            proxy.hold.set(true);
            List<CompletableFuture<PublishResult>> accepted = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                accepted.add(registry.sender().sendAsync(connection, message(full, "m" + i)));
                Thread.sleep(30);
            }
            CompletableFuture<PublishResult> rejected =
                    registry.sender().sendAsync(connection, message(full, "overflow"));

            assertThat(rejected).isCompletedExceptionally();
            assertThat(failureOf(rejected))
                    .isInstanceOf(GcpDeliveryException.class)
                    .hasMessageContaining("queue of its ordering key is full")
                    .hasMessageContaining("max-queued-messages-per-key")
                    .hasMessageNotContaining("overflow");
            assertThatThrownBy(() ->
                            registry.sender().sendNow(connection, message(full, "overflow"), Duration.ofSeconds(5)))
                    .isInstanceOf(GcpDeliveryException.class)
                    .hasMessageContaining("queue of its ordering key is full");

            proxy.hold.set(false);
            for (CompletableFuture<PublishResult> future : accepted) {
                assertThat(failureOf(future)).isNull();
            }
            registry.close();
        }
    }

    @Test
    void aSendNowThatTimesOutWhileWaitingIsWithdrawnAndNeverPublished() throws Exception {
        String topic = EmulatorSupport.createTopic("withdraw");
        String subscription = EmulatorSupport.createSubscription(topic, "withdraw-sub", false);
        try (HoldingProxy proxy = new HoldingProxy()) {
            GcpConnectionRegistry registry = registry(proxy, 1000);
            GcpConnection connection = registry.connection("gcp");
            String full = warmUp(registry, topic);
            EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20));

            proxy.hold.set(true);
            CompletableFuture<PublishResult> first = registry.sender().sendAsync(connection, message(full, "m1"));
            Thread.sleep(200);
            assertThatThrownBy(() -> registry.sender().sendNow(connection, message(full, "m2"), Duration.ofSeconds(1)))
                    .isInstanceOf(GcpDeliveryException.class)
                    .hasMessageContaining("no answer within");
            proxy.hold.set(false);
            assertThat(failureOf(first)).isNull();
            assertThat(registry.sender()
                            .sendNow(connection, message(full, "m3"))
                            .messageId())
                    .isNotBlank();

            List<PubsubMessage> arrived = EmulatorSupport.pull(subscription, 2, Duration.ofSeconds(20));
            assertThat(arrived).extracting(m -> m.getData().toStringUtf8()).containsExactlyInAnyOrder("m1", "m3");
            // the withdrawn message never arrives, also not late
            assertThat(EmulatorSupport.stayEmpty(subscription, Duration.ofSeconds(3)))
                    .isTrue();
            registry.close();
        }
    }
}
