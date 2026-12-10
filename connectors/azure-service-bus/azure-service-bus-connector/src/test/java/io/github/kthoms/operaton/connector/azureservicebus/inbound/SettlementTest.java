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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

    /**
     * Runs "slow" (held in the engine until released) and "fail" (in its 60 s backoff) on a consumer with the given
     * concurrency, closes it on another thread (interrupted first when {@code interruptCloser}), releases "slow" after 2
     * s and waits for the close.
     *
     * @return how long the close took and whether the closing thread was still interrupted afterwards
     */
    private static StopRun stopWhileSlowAndFailing(String queue, int concurrency, boolean interruptCloser)
            throws InterruptedException {
        InboundSubscription subscription = InboundSubscription.builder(queue)
                .connection("azure")
                .queue(queue)
                .startProcess("unused")
                .concurrency(concurrency)
                .retryBackoff(Duration.ofSeconds(60))
                .build();
        SlowAndFailing handler = new SlowAndFailing(subscription);
        ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(20));
        AtomicReference<Duration> took = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean interruptedAfter = new java.util.concurrent.atomic.AtomicBoolean();
        Thread closer = new Thread(
                () -> {
                    if (interruptCloser) {
                        Thread.currentThread().interrupt();
                    }
                    long start = System.nanoTime();
                    consumer.close();
                    took.set(Duration.ofNanos(System.nanoTime() - start));
                    interruptedAfter.set(Thread.interrupted());
                },
                "test-close");
        try {
            consumer.start();
            EmulatorSupport.sendToQueue(queue, "\"slow\"");
            EmulatorSupport.sendToQueue(queue, "\"fail\"");
            // "slow" is in the engine, "fail" in its backoff, the other handler slots are idle
            await().atMost(Duration.ofSeconds(30)).until(() -> handler.calls.get() == 2);
            Thread.sleep(500);

            closer.start();
            // the stop ends the backoff of "fail" at once and abandons it, but waits for "slow"
            Thread.sleep(2000);
            assertThat(closer.isAlive()).isTrue();
            handler.releaseSlow.countDown();
            closer.join(30_000);
            assertThat(closer.isAlive()).isFalse();
            assertThat(consumer.failures()).isEmpty();
        } finally {
            handler.releaseSlow.countDown();
            consumer.close();
        }
        return new StopRun(took.get(), interruptedAfter.get());
    }

    private record StopRun(Duration closeTook, boolean interruptedAfter) {}

    /**
     * A stop adds at most one delivery to a message, whatever the concurrency: an idle handler slot that receives a
     * message while stopping (here "fail", just abandoned by the stop) holds it unsettled until the client closed, so no
     * other slot receives it again. Its lock is dropped and Service Bus counts that delivery. The queue's
     * {@code MaxDeliveryCount} is 3: when every idle slot abandoned what it received, "fail" went round the idle slots
     * and was dead-lettered with 4 slots or more.
     */
    @ParameterizedTest
    @ValueSource(ints = {3, 5})
    void aStopAddsAtMostOneDeliveryWhateverTheConcurrency(int concurrency) throws InterruptedException {
        // one queue for every concurrency: each run leaves it empty (asserted), and the emulator holds at most 50
        // entities
        String queue = "in-stop-concurrency";

        stopWhileSlowAndFailing(queue, concurrency, false);

        // delivery 0 failed in the engine and was abandoned by the stop; an idle slot received it (delivery 1) and held
        // it until the client closed; the lock (10 s) then expired: delivery 2 is the next one
        assertThat(EmulatorSupport.receiveFromQueue(queue, 1, Duration.ofSeconds(25)))
                .singleElement()
                .satisfies(m -> {
                    assertThat(m.getBody().toString()).isEqualTo("\"fail\"");
                    assertThat(m.getDeliveryCount()).isEqualTo(2);
                });
        assertThat(EmulatorSupport.receiveFromQueue(
                        queue,
                        com.azure.messaging.servicebus.models.SubQueue.DEAD_LETTER_QUEUE,
                        1,
                        Duration.ofSeconds(2)))
                .isEmpty();
        // "slow" was completed
        assertThat(EmulatorSupport.queueStaysEmpty(queue, Duration.ofSeconds(2)))
                .isTrue();
    }

    /**
     * An interrupted closing thread keeps the stop order: it still waits for the handler in the engine, the message in
     * its backoff is still available again at once, and the interrupt is restored when close() returns.
     */
    @Test
    void anInterruptedCloseStillWaitsForTheHandlersAndRestoresTheInterrupt() throws InterruptedException {
        StopRun run = stopWhileSlowAndFailing("in-stop-interrupted", 2, true);

        // "slow" was released 2 s after the close started
        assertThat(run.closeTook()).isGreaterThan(Duration.ofMillis(1900));
        assertThat(run.interruptedAfter()).isTrue();
        assertThat(EmulatorSupport.receiveFromQueue("in-stop-interrupted", 1, Duration.ofSeconds(4)))
                .singleElement()
                .satisfies(m -> {
                    assertThat(m.getBody().toString()).isEqualTo("\"fail\"");
                    assertThat(m.getDeliveryCount()).isEqualTo(1);
                });
        assertThat(EmulatorSupport.queueStaysEmpty("in-stop-interrupted", Duration.ofSeconds(2)))
                .isTrue();
    }

    /** Stays in the engine, ignoring interrupts, until released. */
    private static final class Stuck extends MessageHandler {
        final java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        final AtomicInteger calls = new AtomicInteger();

        Stuck(InboundSubscription subscription) {
            super(subscription, null);
        }

        @Override
        void verifyEngine() {}

        @Override
        void handle(InboundMessage message) {
            calls.incrementAndGet();
            entered.countDown();
            long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
            while (release.getCount() > 0 && System.nanoTime() < deadline) {
                try {
                    release.await(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    // ignored on purpose: an engine call that does not react to interrupts
                }
            }
        }
    }

    /**
     * A handler still in the engine after the shutdown timeout does not hold the stop: close() returns within its
     * bound (shutdown timeout + client stop + 1 s + client close), the late completion fails on the closed link, and
     * the message comes back once its lock (10 s) expired, without a processor failure.
     */
    @Test
    void aHandlerStillInTheEngineAfterTheShutdownTimeoutDoesNotHoldTheStop() throws InterruptedException {
        InboundSubscription subscription = subscription("in-stop-stuck", Duration.ofSeconds(1));
        Stuck handler = new Stuck(subscription);
        ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(2));
        long closed;
        Duration took;
        try {
            consumer.start();
            EmulatorSupport.sendToQueue("in-stop-stuck", "\"stuck\"");
            assertThat(handler.entered.await(30, java.util.concurrent.TimeUnit.SECONDS))
                    .isTrue();

            long start = System.nanoTime();
            consumer.close();
            closed = System.nanoTime();
            took = Duration.ofNanos(closed - start);
            assertThat(consumer.failures()).isEmpty();
        } finally {
            handler.release.countDown();
            consumer.close();
        }

        assertThat(took).isBetween(Duration.ofMillis(1900), Duration.ofSeconds(13));
        assertThat(EmulatorSupport.receiveFromQueue("in-stop-stuck", 1, Duration.ofSeconds(25)))
                .singleElement()
                .satisfies(m -> {
                    assertThat(m.getBody().toString()).isEqualTo("\"stuck\"");
                    assertThat(m.getDeliveryCount()).isEqualTo(1);
                });
        assertThat(handler.calls.get()).isEqualTo(1);
    }

    /** Calls close() of its own consumer from the handler thread and records what happened. */
    private static final class ClosingFromHandler extends MessageHandler {
        final AtomicReference<ServiceBusProcessConsumer> consumer = new AtomicReference<>();
        final AtomicReference<RuntimeException> thrown = new AtomicReference<>();
        final AtomicReference<Duration> took = new AtomicReference<>();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);

        ClosingFromHandler(InboundSubscription subscription) {
            super(subscription, null);
        }

        @Override
        void verifyEngine() {}

        @Override
        void handle(InboundMessage message) {
            long start = System.nanoTime();
            try {
                consumer.get().close();
            } catch (RuntimeException e) {
                thrown.set(e);
            } finally {
                took.set(Duration.ofNanos(System.nanoTime() - start));
                done.countDown();
            }
        }
    }

    /**
     * close() on one of the consumer's own handler threads would wait for itself until the shutdown timeout: it fails
     * at once instead, and the consumer goes on and can be closed from another thread.
     */
    @Test
    void closeFromItsOwnHandlerThreadFailsAtOnce() throws InterruptedException {
        // shares its queue with the stuck-handler test, which leaves it empty
        InboundSubscription subscription = subscription("in-stop-stuck", Duration.ofSeconds(1));
        ClosingFromHandler handler = new ClosingFromHandler(subscription);
        ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(20));
        handler.consumer.set(consumer);
        try (consumer) {
            consumer.start();
            EmulatorSupport.sendToQueue("in-stop-stuck", "{}");
            assertThat(handler.done.await(30, java.util.concurrent.TimeUnit.SECONDS))
                    .isTrue();

            assertThat(handler.thrown.get())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("handler thread");
            assertThat(handler.took.get()).isLessThan(Duration.ofSeconds(1));
            assertThat(consumer.isRunning()).isTrue();
        }
        // the handler returned normally: the message was completed
        assertThat(EmulatorSupport.queueStaysEmpty("in-stop-stuck", Duration.ofSeconds(3)))
                .isTrue();
    }

    /**
     * Stopping a session subscription: the message in its backoff is abandoned at once and stays in its session, which
     * this consumer holds locked until the client closed, so no other handler receives it meanwhile; once closed the
     * session is free and the message is available again, with one delivery counted.
     */
    @Test
    void aSessionSubscriptionStopAbandonsTheMessageInItsBackoff() throws InterruptedException {
        InboundSubscription subscription = InboundSubscription.builder("in-session-stop")
                .connection("azure")
                .queue("in-session-stop")
                .startProcess("unused")
                .sessions(true)
                .maxConcurrentSessions(2)
                .retryBackoff(Duration.ofSeconds(60))
                .build();
        FailingOnce handler = new FailingOnce(subscription, new IllegalStateException("not yet"));
        ServiceBusProcessConsumer consumer = ServiceBusProcessConsumer.create(
                subscription, registry.connection("azure"), handler, Duration.ofSeconds(20));
        Duration took;
        try {
            consumer.start();
            EmulatorSupport.sendToQueue("in-session-stop", "\"fail\"", Map.of(), "s-1");
            await().atMost(Duration.ofSeconds(30)).until(() -> handler.calls.get() == 1);
            // the handler is in its backoff now
            Thread.sleep(500);

            long start = System.nanoTime();
            consumer.close();
            took = Duration.ofNanos(System.nanoTime() - start);
            assertThat(consumer.failures()).isEmpty();
        } finally {
            consumer.close();
        }

        // the backoff (60 s) ended at once
        assertThat(took).isLessThan(Duration.ofSeconds(10));
        assertThat(handler.calls.get()).isEqualTo(1);
        // available at once: closing the client released the session lock (the message lock is 10 s)
        assertThat(EmulatorSupport.receiveFromSessionQueue("in-session-stop", 1, Duration.ofSeconds(4)))
                .singleElement()
                .satisfies(m -> {
                    assertThat(m.getBody().toString()).isEqualTo("\"fail\"");
                    assertThat(m.getSessionId()).isEqualTo("s-1");
                    assertThat(m.getDeliveryCount()).isEqualTo(1);
                });
    }
}
