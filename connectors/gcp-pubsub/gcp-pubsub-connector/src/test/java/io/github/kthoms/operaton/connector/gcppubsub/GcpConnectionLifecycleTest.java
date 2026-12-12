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
import com.google.cloud.pubsub.v1.Publisher;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import io.grpc.ManagedChannel;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Channels, publishers and failures around {@link GcpConnection#close()} (no server needed: nothing connects). */
class GcpConnectionLifecycleTest {

    private final List<Throwable> uncaught = new CopyOnWriteArrayList<>();
    private Thread.UncaughtExceptionHandler previousHandler;

    @BeforeEach
    void captureUncaughtExceptions() {
        previousHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> uncaught.add(error));
    }

    @AfterEach
    void restoreUncaughtHandler() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler);
    }

    private static GcpConnectionRegistry registry() {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:1");
        config.setProjectId("p");
        return new GcpConnectionRegistry(Map.of("gcp", config), null, DeliveryFailureHandler.logging());
    }

    @Test
    void closingTheConnectionClosesTheChannelsOfItsPublishersAndSubscribers() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.publisher(TopicName.of("p", "t1"));
        connection.publisher(TopicName.of("p", "t2"));
        connection.newSubscriber(connection.subscription("s"), (message, consumer) -> {}, builder -> {});
        List<ManagedChannel> channels = connection.channels();
        assertThat(channels).hasSize(3);
        assertThat(channels).noneMatch(ManagedChannel::isShutdown);

        registry.close();

        assertThat(channels).allMatch(ManagedChannel::isShutdown);
    }

    @Test
    void aPublisherAfterCloseFailsLoudlyAndCreatesNothing() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.close();

        assertThatThrownBy(() -> connection.publisher(TopicName.of("p", "t")))
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("'gcp' is closed");
        assertThat(connection.channels()).isEmpty();
        registry.close();
    }

    @Test
    void sendNowOnAShutDownPublisherFailsWithATopicAndConnectionNamingException() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        TopicName topic = TopicName.of("p", "shut");
        Publisher publisher = connection.publisher(topic);
        publisher.shutdown();
        OutboundMessage message = new OutboundMessage(topic.toString(), "x", Map.of(), null);

        assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class)
                .hasMessageContaining("projects/p/topics/shut")
                .hasMessageContaining("'gcp'")
                .hasMessageContaining("the publisher was shut down before the message was sent")
                .hasRootCauseInstanceOf(IllegalStateException.class);
        registry.close();
    }

    @Test
    void sendNowOnAClosedConnectionFailsWithADeliveryException() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.close();
        OutboundMessage message = new OutboundMessage("projects/p/topics/t", "x", Map.of(), null);

        assertThatThrownBy(() -> registry.sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class)
                .hasMessageContaining("projects/p/topics/t")
                .hasMessageContaining("is closed");
        registry.close();
    }

    @Test
    void closingTwiceAtTheSameTimeShutsEachPublisherDownOnceAndLeavesNothingUncaught() throws Exception {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        for (int i = 0; i < 5; i++) {
            connection.publisher(TopicName.of("p", "t" + i));
        }
        int closers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(closers);
        CountDownLatch go = new CountDownLatch(1);
        List<ILoggingEvent> events;
        try (LogCapture capture = new LogCapture()) {
            List<Future<?>> done = new java.util.ArrayList<>();
            for (int i = 0; i < closers; i++) {
                done.add(pool.submit(() -> {
                    go.await();
                    connection.close();
                    return null;
                }));
            }
            go.countDown();
            for (Future<?> future : done) {
                future.get(60, TimeUnit.SECONDS);
            }
            // a closer that removed nothing returns before the shutdown threads of the others end: join them all
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (thread.getName().equals("operaton-pubsub-close-gcp")) {
                    thread.join(TimeUnit.SECONDS.toMillis(30));
                }
            }
            events = capture.events();
        } finally {
            pool.shutdownNow();
        }

        // a second shutdown of the same publisher fails with "already shut-down" and is logged: none may be
        assertThat(events)
                .extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(message -> message.startsWith("Cannot shut down a publisher"));
        assertThat(uncaught).isEmpty();
        registry.close();
    }

    @Test
    void aPublisherShutDownByItsCallerDoesNotMakeCloseFailOnTheCloseThread() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.publisher(TopicName.of("p", "shut")).shutdown();

        registry.close();

        assertThat(uncaught).isEmpty();
    }

    @Test
    void aFailedPublisherShutdownIsLoggedWithTheConnectionAndTheReasonNotLost() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.publisher(TopicName.of("p", "shut")).shutdown();
        connection.publisher(TopicName.of("p", "healthy"));

        List<ILoggingEvent> events;
        try (LogCapture capture = new LogCapture()) {
            // close() joins its shutdown threads, so the warning is logged before it returns
            registry.close();
            events = capture.events();
        }

        assertThat(uncaught).isEmpty();
        List<ILoggingEvent> failures = events.stream()
                .filter(e -> e.getFormattedMessage().startsWith("Cannot shut down a publisher"))
                .toList();
        // exactly one: the healthy publisher shuts down without a warning
        assertThat(failures).hasSize(1);
        ILoggingEvent failure = failures.get(0);
        assertThat(failure.getLevel()).isEqualTo(Level.WARN);
        assertThat(failure.getFormattedMessage())
                .isEqualTo("Cannot shut down a publisher of Google Cloud connection 'gcp': IllegalStateException");
        assertThat(failure.getThrowableProxy()).isNotNull();
        assertThat(failure.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
        assertThat(failure.getThreadName()).isEqualTo("operaton-pubsub-close-gcp");
    }

    @Test
    void closingAgainAfterCloseIsANoOpWithoutWarningsOrUncaughtFailures() {
        GcpConnectionRegistry registry = registry();
        GcpConnection connection = registry.connection("gcp");
        connection.publisher(TopicName.of("p", "t"));
        List<ManagedChannel> channels = connection.channels();

        List<ILoggingEvent> events;
        try (LogCapture capture = new LogCapture()) {
            connection.close();
            connection.close();
            registry.close();
            events = capture.events();
        }

        assertThat(uncaught).isEmpty();
        assertThat(events).noneMatch(e -> e.getLevel().isGreaterOrEqual(Level.WARN));
        assertThat(channels).allMatch(ManagedChannel::isShutdown);
    }

    @Test
    void publishersRequestedWhileTheConnectionClosesAreEitherClosedByCloseOrRefusedAndTheirChannelsShutDown()
            throws Exception {
        for (int round = 0; round < 20; round++) {
            GcpConnectionRegistry registry = registry();
            GcpConnection connection = registry.connection("gcp");
            connection.publisher(TopicName.of("p", "before"));
            int callers = 6;
            ExecutorService pool = Executors.newFixedThreadPool(callers + 1);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> results = new java.util.ArrayList<>();
            try {
                for (int i = 0; i < callers; i++) {
                    TopicName topic = TopicName.of("p", "racing-" + i);
                    results.add(pool.submit(() -> {
                        go.await();
                        try {
                            return connection.publisher(topic);
                        } catch (GcpPubSubException e) {
                            return e;
                        }
                    }));
                }
                Future<?> closer = pool.submit(() -> {
                    go.await();
                    connection.close();
                    return null;
                });
                go.countDown();
                closer.get(60, TimeUnit.SECONDS);
                for (Future<Object> result : results) {
                    Object outcome = result.get(60, TimeUnit.SECONDS);
                    if (outcome instanceof GcpPubSubException refused) {
                        assertThat(refused).hasMessageContaining("'gcp' is closed");
                    } else {
                        assertThat(outcome).as("round " + round).isInstanceOf(Publisher.class);
                    }
                }
            } finally {
                pool.shutdownNow();
            }
            // the shutdown thread of a publisher() call that lost the race is not joined by anyone: wait for it here
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (thread.getName().equals("operaton-pubsub-close")) {
                    thread.join(TimeUnit.SECONDS.toMillis(30));
                    assertThat(thread.isAlive()).as("round " + round).isFalse();
                }
            }

            assertThat(connection.channels()).as("round " + round).allMatch(ManagedChannel::isShutdown);
            assertThat(uncaught).as("round " + round).isEmpty();
            assertThatThrownBy(() -> connection.publisher(TopicName.of("p", "after")))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("is closed");
            registry.close();
        }
    }

    private static final class LogCapture implements AutoCloseable {
        private final ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GcpConnection.class);
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        LogCapture() {
            appender.start();
            logger.addAppender(appender);
        }

        List<ILoggingEvent> events() {
            return new java.util.ArrayList<>(appender.list);
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }
}
