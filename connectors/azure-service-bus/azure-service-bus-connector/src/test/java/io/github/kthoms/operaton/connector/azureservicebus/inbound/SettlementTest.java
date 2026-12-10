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
     * A thread interrupted during the retry backoff still abandons the message at once, and the message comes back at
     * once over the same connection. The interrupt must reach neither the blocking abandon (it would throw at once) nor
     * the client after the handler returned: the client signals its AMQP I/O through an NIO pipe, which an interrupted
     * thread closes, and the client then rebuilds the whole connection (about 6 s on the emulator) before the message
     * comes back. With a 60 s backoff and a 10 s lock, only a prompt abandon on a live connection brings it back within
     * 3 s.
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

            await().atMost(Duration.ofSeconds(3)).until(() -> handler.calls.get() == 2);
            assertThat(consumer.failures()).isEmpty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    /** Holds the message "slow" in the engine until released, fails every other one. */
    private static final class SlowAndFailing extends MessageHandler {
        final java.util.concurrent.CountDownLatch releaseSlow = new java.util.concurrent.CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        SlowAndFailing(InboundSubscription subscription) {
            super(subscription, null);
        }

        @Override
        void verifyEngine() {}

        @Override
        void handle(InboundMessage message) {
            calls.incrementAndGet();
            if (!message.body().equals("\"slow\"")) {
                throw new IllegalStateException("not yet");
            }
            try {
                if (!releaseSlow.await(30, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IllegalStateException("never released");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * A message abandoned while stopping is available again at once, also while the stop still waits for another
     * handler. A handler that returned to the client while it closes lets it take one more message (here the one just
     * abandoned), which it never hands to a handler, so that message would only come back after its lock (10 s), with
     * one more delivery counted. The handlers therefore return only after the client stopped receiving.
     */
    @Test
    void aMessageAbandonedWhileTheStopWaitsForAnotherHandlerIsAvailableAgainAtOnce() throws InterruptedException {
        InboundSubscription subscription = InboundSubscription.builder("in-stop-parallel")
                .connection("azure")
                .queue("in-stop-parallel")
                .startProcess("unused")
                .concurrency(2)
                .retryBackoff(Duration.ofSeconds(60))
                .build();
        SlowAndFailing handler = new SlowAndFailing(subscription);
        ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(20));
        Thread closer = new Thread(consumer::close, "test-close");
        try {
            consumer.start();
            EmulatorSupport.sendToQueue("in-stop-parallel", "\"slow\"");
            EmulatorSupport.sendToQueue("in-stop-parallel", "\"fail\"");
            // "slow" is in the engine, "fail" in its backoff
            await().atMost(Duration.ofSeconds(30)).until(() -> handler.calls.get() == 2);
            Thread.sleep(500);

            closer.start();
            // the stop ends the backoff of "fail" at once and abandons it, but waits for "slow"
            Thread.sleep(2000);
            handler.releaseSlow.countDown();
            closer.join(30_000);
            assertThat(closer.isAlive()).isFalse();
        } finally {
            handler.releaseSlow.countDown();
            consumer.close();
        }

        assertThat(EmulatorSupport.receiveFromQueue("in-stop-parallel", 1, Duration.ofSeconds(4)))
                .singleElement()
                .satisfies(m -> {
                    assertThat(m.getBody().toString()).isEqualTo("\"fail\"");
                    assertThat(m.getDeliveryCount()).isEqualTo(1);
                });
        // "slow" was completed
        assertThat(EmulatorSupport.queueStaysEmpty("in-stop-parallel", Duration.ofSeconds(2)))
                .isTrue();
    }
}
