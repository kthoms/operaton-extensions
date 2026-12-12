/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pulsar.producer.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.pulsar.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarDeliveryException;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** A fatal error from a failure handler during {@code close()} does not leave the producers and client open. */
class AfterCommitCloseErrorTest {

    @Test
    void theSenderIsClosedAndEveryAbandonedMessageReportedEvenWhenAHandlerThrowsAFatalError() throws Exception {
        List<String> reported = new CopyOnWriteArrayList<>();
        PulsarMessageSender sender = PulsarMessageSender.create(
                "pulsar://localhost:1",
                null,
                Map.of(),
                Map.of(),
                Duration.ofSeconds(1),
                DeliveryFailureHandler.logging(),
                new AfterCommitDispatcher(1, 10, Duration.ofMillis(200)));
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        sender.dispatcher()
                .submit(task(
                        "running",
                        () -> {
                            running.countDown();
                            try {
                                never.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        },
                        reported,
                        false));
        running.await();
        sender.dispatcher().submit(task("first", () -> {}, reported, true));
        sender.dispatcher().submit(task("second", () -> {}, reported, false));

        assertThatThrownBy(sender::close).isInstanceOf(InternalError.class);

        assertThat(reported).containsExactly("first", "second");
        assertThatThrownBy(() -> sender.sendNow(OutboundMessage.builder("t").build()))
                .isInstanceOf(PulsarDeliveryException.class)
                .hasStackTraceContaining("closed");
    }

    private static AfterCommitDispatcher.Task task(String id, Runnable run, List<String> reported, boolean fatal) {
        return new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                run.run();
            }

            @Override
            public String description() {
                return id;
            }

            @Override
            public void onAbandoned(RuntimeException reason) {
                reported.add(id);
                if (fatal) {
                    throw new InternalError("fatal");
                }
            }
        };
    }
}
