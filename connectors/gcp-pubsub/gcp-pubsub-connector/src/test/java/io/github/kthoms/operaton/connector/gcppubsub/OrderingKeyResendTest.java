/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Messages of an ordering key whose publisher is paused by an earlier failure are cancelled by the client without
 * being sent; the sender resumes the key and sends each of them once more, so they report the real failure (or
 * succeed) and never the cancellation.
 */
class OrderingKeyResendTest {

    @Test
    void messagesCancelledBehindAFailedMessageAreSentAgainAndReportTheRealFailureThenTheKeyWorksAgain()
            throws Exception {
        String topic = EmulatorSupport.createTopic("resend");
        try (GcpConnectionRegistry registry = new GcpConnectionRegistry(
                Map.of("gcp", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            OutboundMessage warmup = new OutboundMessage(full, "warmup", Map.of(), "key");
            assertThat(registry.sender().sendNow(connection, warmup).messageId())
                    .isNotBlank();

            EmulatorSupport.deleteTopic(topic);
            int threads = 12;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Throwable>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int n = i;
                results.add(pool.submit(() -> {
                    go.await();
                    try {
                        registry.sender().sendNow(connection, new OutboundMessage(full, "m" + n, Map.of(), "key"));
                        return null;
                    } catch (GcpDeliveryException e) {
                        return e;
                    }
                }));
            }
            go.countDown();
            for (Future<Throwable> result : results) {
                Throwable failure = result.get();
                assertThat(failure).isInstanceOf(GcpDeliveryException.class);
                assertThat(failure.getMessage()).contains("NOT_FOUND").doesNotContain("CancellationException");
            }
            pool.shutdownNow();

            // the key is not left paused: once the topic exists again, the next message with the key is published
            EmulatorSupport.createTopicNamed(topic);
            assertThat(registry.sender()
                            .sendNow(connection, new OutboundMessage(full, "after", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();
        }
    }
}
