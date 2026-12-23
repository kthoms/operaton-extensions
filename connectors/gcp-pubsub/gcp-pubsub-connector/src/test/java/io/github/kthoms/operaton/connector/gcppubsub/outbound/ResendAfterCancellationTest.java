/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.core.ApiFuture;
import com.google.api.core.SettableApiFuture;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.pubsub.v1.PubsubMessage;
import io.github.kthoms.operaton.connector.gcppubsub.EmulatorSupport;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A keyed message that the client cancels before sending it (its bookkeeping of an earlier failure of the key) is
 * published again, at most {@link MessageSender#MAX_RESENDS} times. The real client cancels a message at most twice in
 * a row (once per earlier failure, once more when the resend lands while the client still holds the failed task), and
 * neither can be produced on demand against the emulator, so the cancellations come from the publish seam here; every
 * publish that is not cancelled goes to the emulator through {@link MessageSender#publishAtOnce}.
 */
class ResendAfterCancellationTest {

    @RegisterExtension
    static ProcessEngineExtension engine =
            ProcessEngineExtension.builder().closeEngineAfterAllTests().build();

    /** Cancels the message with the body {@code cancelled} the given number of times, then publishes it for real. */
    private static final class CancelledTimes implements MessageSender.PublishCall {
        final AtomicInteger left;
        final AtomicInteger calls = new AtomicInteger();

        CancelledTimes(int times) {
            left = new AtomicInteger(times);
        }

        @Override
        public ApiFuture<String> publish(Publisher publisher, PubsubMessage message) {
            if (message.getData().toStringUtf8().equals("cancelled")) {
                calls.incrementAndGet();
                if (left.getAndDecrement() > 0) {
                    SettableApiFuture<String> cancelled = SettableApiFuture.create();
                    cancelled.cancel(false);
                    return cancelled;
                }
            }
            return MessageSender.publishAtOnce(publisher, message);
        }
    }

    private static OutboundMessage message(String topic, String body) {
        return new OutboundMessage(topic, body, Map.of(), "key");
    }

    @Test
    void aMessageCancelledAsOftenAsTheBoundAllowsIsStillSentExactlyOnce() throws Exception {
        String topic = EmulatorSupport.createTopic("resend-bound");
        String subscription = EmulatorSupport.createSubscription(topic, "resend-bound-sub", true);
        CancelledTimes publishing = new CancelledTimes(MessageSender.MAX_RESENDS);
        try (GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            MessageSender sender =
                    new MessageSender(DeliveryFailureHandler.logging(), publishing, Duration.ofSeconds(2));

            assertThat(sender.sendNow(connection, message(full, "cancelled")).messageId())
                    .isNotBlank();
            assertThat(publishing.calls.get()).isEqualTo(MessageSender.MAX_RESENDS + 1);

            List<String> delivered = EmulatorSupport.pull(subscription, 1, Duration.ofSeconds(20)).stream()
                    .map(m -> m.getData().toStringUtf8())
                    .toList();
            assertThat(delivered).containsExactly("cancelled");
        }
    }

    @Test
    void aMessageCancelledOnceMoreThanTheBoundIsReportedAndTheKeyWorksAgain() throws Exception {
        String topic = EmulatorSupport.createTopic("resend-over");
        CancelledTimes publishing = new CancelledTimes(MessageSender.MAX_RESENDS + 1);
        try (GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            MessageSender sender =
                    new MessageSender(DeliveryFailureHandler.logging(), publishing, Duration.ofSeconds(2));

            Throwable failure;
            try {
                sender.sendAsync(connection, message(full, "cancelled")).get(30, TimeUnit.SECONDS);
                failure = null;
            } catch (ExecutionException e) {
                failure = e.getCause();
            }
            assertThat(failure).isInstanceOf(GcpDeliveryException.class);
            assertThat(failure.getMessage()).contains("cancelled behind an earlier failed message of the ordering key");
            assertThat(publishing.calls.get()).isEqualTo(MessageSender.MAX_RESENDS + 1);

            // the bound does not leave the key paused or busy
            assertThat(sender.sendNow(connection, message(full, "after")).messageId())
                    .isNotBlank();
        }
    }
}
