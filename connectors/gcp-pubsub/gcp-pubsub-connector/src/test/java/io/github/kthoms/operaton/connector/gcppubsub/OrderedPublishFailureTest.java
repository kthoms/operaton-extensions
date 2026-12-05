/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Messages with one ordering key are published one at a time, so a failure of the first never cancels the ones behind
 * it inside the client: every one reports its own failure (never a bare cancellation), the key works again once the
 * topic is healthy, and the publisher shuts down at once.
 *
 * <p>The first publish is held back in a proxy in front of the emulator while the others queue behind it on the same
 * key.
 */
class OrderedPublishFailureTest {

    @Test
    void everyQueuedMessageBehindAFailedOneReportsItsOwnFailureAndTheKeyWorksAgain() throws Exception {
        String topic = EmulatorSupport.createTopic("resend");
        try (HoldingProxy proxy = new HoldingProxy()) {
            GcpConnectionConfig config = proxy.connectionConfig(1000);
            GcpConnectionRegistry registry =
                    new GcpConnectionRegistry(Map.of("gcp", config), null, DeliveryFailureHandler.logging());
            GcpConnection connection = registry.connection("gcp");
            String full = connection.topic(topic).toString();
            OutboundMessage warmup = new OutboundMessage(full, "warmup", Map.of(), "key");
            assertThat(registry.sender().sendNow(connection, warmup).messageId())
                    .isNotBlank();

            EmulatorSupport.deleteTopic(topic);
            int messages = 8;
            ExecutorService pool = Executors.newFixedThreadPool(messages);
            proxy.hold.set(true);
            List<Future<Throwable>> results = new ArrayList<>();
            for (int i = 0; i < messages; i++) {
                int n = i;
                results.add(pool.submit(() -> {
                    try {
                        registry.sender().sendNow(connection, new OutboundMessage(full, "m" + n, Map.of(), "key"));
                        return null;
                    } catch (GcpDeliveryException e) {
                        return e;
                    }
                }));
                // the first publish is on its way (and held), the following ones queue behind it
                Thread.sleep(50);
            }
            Thread.sleep(300);
            proxy.hold.set(false);

            for (Future<Throwable> result : results) {
                Throwable failure = result.get(30, java.util.concurrent.TimeUnit.SECONDS);
                assertThat(failure).isInstanceOf(GcpDeliveryException.class);
                assertThat(failure.getMessage()).contains("NOT_FOUND").doesNotContain("Cancellation");
            }
            pool.shutdownNow();

            // the key is not left paused: once the topic exists again, the next message with the key is published
            EmulatorSupport.createTopicNamed(topic);
            assertThat(registry.sender()
                            .sendNow(connection, new OutboundMessage(full, "after", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();

            // a publisher whose messages all failed shuts down at once
            long start = System.nanoTime();
            registry.close();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        }
    }
}
