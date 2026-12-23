/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.core.SettableApiFuture;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.pubsub.v1.PubsubMessage;
import io.github.kthoms.operaton.connector.gcppubsub.EmulatorSupport;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A publish whose future never completes (the client library holds the message of an ordering key for good) must not
 * block the key for ever: after the publish timeout the message and the ones waiting behind it fail loudly, and the
 * next message of the key is published, on a new publisher, to the emulator.
 *
 * <p>The never completing future is injected at the one place the sender calls the client library; everything else is
 * real: the publishers, the emulator, the engine transaction of {@code sendAfterCommit}.
 */
class PublishStallTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    /** Publishes through the real publisher the way the connector does ({@code publishAtOnce}), except the message with the body {@code stuck}, which never completes. */
    private static final class StuckOnce implements MessageSender.PublishCall {
        final SettableApiFuture<String> never = SettableApiFuture.create();
        final List<Publisher> used = new CopyOnWriteArrayList<>();

        @Override
        public com.google.api.core.ApiFuture<String> publish(Publisher publisher, PubsubMessage message) {
            used.add(publisher);
            return message.getData().toStringUtf8().equals("stuck")
                    ? never
                    : MessageSender.publishAtOnce(publisher, message);
        }
    }

    private static OutboundMessage message(String topic, String body) {
        return new OutboundMessage(topic, body, Map.of(), "key");
    }

    private static Throwable failureOf(CompletableFuture<PublishResult> future) throws Exception {
        try {
            future.get(90, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    @Test
    void aPublishThatNeverCompletesReleasesItsKeyOnANewPublisherAndFailsTheWaitingMessages() throws Exception {
        String topic = EmulatorSupport.createTopic("stall");
        String subscription = EmulatorSupport.createSubscription(topic, "stall-sub", true);
        StuckOnce publishing = new StuckOnce();
        try (GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            MessageSender sender =
                    new MessageSender(DeliveryFailureHandler.logging(), publishing, Duration.ofMillis(100));

            CompletableFuture<PublishResult> stuck = sender.sendAsync(connection, message(full, "stuck"));
            CompletableFuture<PublishResult> waiting1 = sender.sendAsync(connection, message(full, "w1"));
            CompletableFuture<PublishResult> waiting2 = sender.sendAsync(connection, message(full, "w2"));

            Throwable stuckFailure = failureOf(stuck);
            assertThat(stuckFailure).isInstanceOf(GcpDeliveryException.class);
            assertThat(stuckFailure.getMessage())
                    .contains("no answer from Pub/Sub within")
                    .contains("the key was released on a new publisher");
            for (CompletableFuture<PublishResult> waiting : List.of(waiting1, waiting2)) {
                Throwable failure = failureOf(waiting);
                assertThat(failure).isInstanceOf(GcpDeliveryException.class);
                assertThat(failure.getMessage()).contains("not sent: an earlier message of the ordering key");
            }

            // the key works again, on a new publisher
            assertThat(sender.sendNow(connection, message(full, "after")).messageId())
                    .isNotBlank();
            assertThat(publishing.used).hasSize(2);
            assertThat(publishing.used.get(1)).isNotSameAs(publishing.used.get(0));
            // the stuck publisher is actually shut down: the client refuses to publish on it
            org.awaitility.Awaitility.await()
                    .atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> org.assertj.core.api.Assertions.assertThatThrownBy(() -> publishing
                                    .used
                                    .get(0)
                                    .publish(PubsubMessage.newBuilder().build()))
                            .isInstanceOf(IllegalStateException.class));

            // the library finally completes the stuck message: nothing happens to the new state of the key
            publishing.never.set("late-id");
            assertThat(sender.sendNow(connection, message(full, "after-late")).messageId())
                    .isNotBlank();

            List<String> delivered = EmulatorSupport.pull(subscription, 2, Duration.ofSeconds(20)).stream()
                    .map(m -> m.getData().toStringUtf8())
                    .toList();
            assertThat(delivered).containsExactly("after", "after-late");
        }
    }

    @Test
    void aStalledPublishWithoutAnOrderingKeyIsOnlyFailedAndKeepsItsPublisher() throws Exception {
        String topic = EmulatorSupport.createTopic("stall-unkeyed");
        StuckOnce publishing = new StuckOnce();
        try (GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            MessageSender sender =
                    new MessageSender(DeliveryFailureHandler.logging(), publishing, Duration.ofMillis(100));

            Throwable failure =
                    failureOf(sender.sendAsync(connection, new OutboundMessage(full, "stuck", Map.of(), null)));

            assertThat(failure).isInstanceOf(GcpDeliveryException.class);
            assertThat(failure.getMessage()).contains("no answer from Pub/Sub within");
            // nothing waited behind it, so the publisher stays in use
            assertThat(sender.sendNow(connection, new OutboundMessage(full, "after", Map.of(), null))
                            .messageId())
                    .isNotBlank();
            assertThat(publishing.used).hasSize(2);
            assertThat(publishing.used.get(1)).isSameAs(publishing.used.get(0));
        }
    }

    @Test
    void anAfterCommitPublishThatNeverCompletesIsReportedToTheFailureHandler() throws Exception {
        String topic = EmulatorSupport.createTopic("stall-commit");
        StuckOnce publishing = new StuckOnce();
        List<GcpDeliveryException> reported = new CopyOnWriteArrayList<>();
        try (GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            MessageSender sender =
                    new MessageSender((message, failure) -> reported.add(failure), publishing, Duration.ofMillis(100));
            ProcessEngineConfigurationImpl configuration =
                    (ProcessEngineConfigurationImpl) engine.getProcessEngine().getProcessEngineConfiguration();

            configuration.getCommandExecutorTxRequired().execute(commandContext -> {
                sender.sendAfterCommit(connection, message(full, "stuck"));
                return null;
            });

            org.awaitility.Awaitility.await()
                    .atMost(Duration.ofSeconds(60))
                    .untilAsserted(() -> assertThat(reported).hasSize(1));
            assertThat(reported.get(0).getMessage()).contains("no answer from Pub/Sub within");
            // and the key is usable again
            assertThat(sender.sendNow(connection, message(full, "after")).messageId())
                    .isNotBlank();
        }
    }
}
