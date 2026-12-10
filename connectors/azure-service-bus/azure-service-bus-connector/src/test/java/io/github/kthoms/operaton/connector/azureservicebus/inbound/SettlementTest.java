/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.EmulatorSupport;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** How the consumer settles a message whose engine call failed in a way the client would not handle for it. */
class SettlementTest {

    static AzureConnectionRegistry registry;

    @BeforeAll
    static void start() {
        EmulatorSupport.ensureStarted();
        registry = new AzureConnectionRegistry(
                Map.of("azure", EmulatorSupport.connectionConfig()), null, DeliveryFailureHandler.logging());
    }

    @AfterAll
    static void close() {
        registry.close();
    }

    private static InboundSubscription subscription(String queue, Duration backoff) {
        return InboundSubscription.builder(queue)
                .connection("azure")
                .queue(queue)
                .startProcess("unused")
                .retryBackoff(backoff)
                .build();
    }

    /** Fails the first delivery with {@code failure} and records when each delivery happened. */
    private static final class FailingOnce extends MessageHandler {
        final List<Long> nanos = new CopyOnWriteArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<Thread> thread = new AtomicReference<>();
        private final Throwable failure;

        FailingOnce(InboundSubscription subscription, Throwable failure) {
            super(subscription, null);
            this.failure = failure;
        }

        @Override
        void verifyEngine() {}

        @Override
        void handle(InboundMessage message) {
            nanos.add(System.nanoTime());
            thread.set(Thread.currentThread());
            if (calls.incrementAndGet() == 1) {
                FailingOnce.<RuntimeException>sneaky(failure);
            }
        }

        @SuppressWarnings("unchecked")
        private static <T extends Throwable> void sneaky(Throwable t) throws T {
            throw (T) t;
        }
    }

    /**
     * A checked exception thrown sneakily (the compiler does not see it) is handled like a runtime failure: held for
     * the backoff, abandoned, delivered again. It does not reach the client, which would leave the message to its lock
     * (10 s) and report a processor failure.
     */
    @Test
    void aSneakilyThrownCheckedExceptionIsAbandonedAfterTheBackoff() {
        InboundSubscription subscription = subscription("in-sneaky", Duration.ofSeconds(2));
        FailingOnce handler = new FailingOnce(subscription, new IOException("disk gone"));
        try (ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(10))) {
            consumer.start();
            EmulatorSupport.sendToQueue("in-sneaky", "{}");

            await().atMost(Duration.ofSeconds(30)).until(() -> handler.calls.get() == 2);

            Duration gap = Duration.ofNanos(handler.nanos.get(1) - handler.nanos.get(0));
            // after the backoff, well before the lock (10 s) would have expired
            assertThat(gap).isBetween(Duration.ofMillis(1900), Duration.ofSeconds(7));
            assertThat(consumer.failures()).isEmpty();
        }
    }

    /**
     * A thread interrupted during the retry backoff still abandons the message at once: the abandon runs with the
     * interrupt flag cleared. With a 60 s backoff only a prompt abandon brings the message back within seconds (its
     * lock lasts 10 s).
     */
    @Test
    void anInterruptDuringTheBackoffStillAbandonsTheMessageAtOnce() {
        InboundSubscription subscription = subscription("in-interrupt", Duration.ofSeconds(60));
        FailingOnce handler = new FailingOnce(subscription, new IllegalStateException("not yet"));
        try (ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(10))) {
            consumer.start();
            EmulatorSupport.sendToQueue("in-interrupt", "{}");
            await().atMost(Duration.ofSeconds(30)).until(() -> handler.calls.get() == 1);
            // the handler thread is in its backoff now
            Thread.sleep(500);

            handler.thread.get().interrupt();

            await().atMost(Duration.ofSeconds(7)).until(() -> handler.calls.get() == 2);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
