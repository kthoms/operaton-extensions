/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.gax.core.FixedExecutorProvider;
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
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Combinations around the window of {@link OrderedPublishResumeRaceTest} (the failure callback of the client library
 * held up after it handed a failed keyed publish over): consecutive failures of one key, several keys at once, an
 * unkeyed message on the same publisher, and the connection closing inside the window. Every message must get its own
 * outcome, well inside the sender's watchdog.
 */
class OrderedPublishResumeRaceEdgeTest {

    private static final long HOLD_MILLIS = 500;

    private static final class HoldingExecutor extends ScheduledThreadPoolExecutor {
        final AtomicInteger heldUp = new AtomicInteger();

        HoldingExecutor() {
            super(4, runnable -> {
                Thread thread = new Thread(runnable, "race-edge-test-publisher");
                thread.setDaemon(true);
                return thread;
            });
        }

        @Override
        public void execute(Runnable command) {
            super.execute(command);
            boolean inside = StackWalker.getInstance()
                    .walk(frames -> frames.anyMatch(frame -> frame.getClassName()
                                    .startsWith("com.google.cloud.pubsub.v1.SequentialExecutorService$CallbackExecutor")
                            && frame.getMethodName().equals("onFailure")));
            if (inside) {
                heldUp.incrementAndGet();
                try {
                    Thread.sleep(HOLD_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted while holding up the failure callback", e);
                }
            }
        }
    }

    private static Throwable failureOf(CompletableFuture<PublishResult> future) throws Exception {
        try {
            future.get(60, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        }
    }

    private static void assertOwnFailure(Throwable failure, String where) {
        assertThat(failure).as(where).isInstanceOf(GcpDeliveryException.class);
        assertThat(failure.getMessage())
                .as(where)
                .contains("NOT_FOUND")
                .doesNotContain("no answer")
                .doesNotContain("not sent")
                .doesNotContain("Cancellation");
    }

    private static GcpConnection connection(HoldingExecutor executor) {
        GcpConnectionConfig config = EmulatorSupport.connectionConfig();
        config.setPublishTimeout(GcpConnectionConfig.MIN_PUBLISH_TIMEOUT);
        return new GcpConnection(
                "gcp", config, builder -> builder.setExecutorProvider(FixedExecutorProvider.create(executor)));
    }

    private static List<CompletableFuture<PublishResult>> burst(
            MessageSender sender, GcpConnection connection, String full, String key, String prefix, int count) {
        List<CompletableFuture<PublishResult>> sent = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            sent.add(sender.sendAsync(connection, new OutboundMessage(full, prefix + i, Map.of(), key)));
        }
        return sent;
    }

    @Test
    void twoFailingBurstsOnOneKeyInARowEachReportTheirOwnFailureAndTheKeyWorksAgain() throws Exception {
        String topic = EmulatorSupport.createTopic("race-twice");
        HoldingExecutor executor = new HoldingExecutor();
        GcpConnection connection = connection(executor);
        try {
            MessageSender sender = new MessageSender(DeliveryFailureHandler.logging());
            String full = connection.topic(topic).toString();
            assertThat(sender.sendNow(connection, new OutboundMessage(full, "warmup", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();
            EmulatorSupport.deleteTopic(topic);

            long start = System.nanoTime();
            for (String round : List.of("a", "b")) {
                List<CompletableFuture<PublishResult>> sent = burst(sender, connection, full, "key", round, 4);
                for (int i = 0; i < sent.size(); i++) {
                    assertOwnFailure(
                            failureOf(sent.get(i)),
                            "round " + round + ", message " + i + ", after "
                                    + Duration.ofNanos(System.nanoTime() - start)
                                            .toMillis() + " ms");
                }
            }
            assertThat(executor.heldUp.get()).isPositive();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));

            EmulatorSupport.createTopicNamed(topic);
            assertThat(sender.sendNow(connection, new OutboundMessage(full, "after", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();
        } finally {
            connection.close();
            executor.shutdownNow();
        }
    }

    @Test
    void severalKeysFailingAtOnceEachReportTheirOwnFailureAndAnUnkeyedMessageIsNotHeldUp() throws Exception {
        String topic = EmulatorSupport.createTopic("race-keys");
        HoldingExecutor executor = new HoldingExecutor();
        GcpConnection connection = connection(executor);
        try {
            MessageSender sender = new MessageSender(DeliveryFailureHandler.logging());
            String full = connection.topic(topic).toString();
            for (String key : List.of("k1", "k2", "k3")) {
                assertThat(sender.sendNow(connection, new OutboundMessage(full, "warmup", Map.of(), key))
                                .messageId())
                        .isNotBlank();
            }
            EmulatorSupport.deleteTopic(topic);

            long start = System.nanoTime();
            List<CompletableFuture<PublishResult>> keyed = new ArrayList<>();
            for (String key : List.of("k1", "k2", "k3")) {
                keyed.addAll(burst(sender, connection, full, key, key + "-m", 3));
            }
            // an unkeyed message on the same publisher while the keyed failures are being handed over
            Throwable unkeyed = null;
            try {
                sender.sendNow(connection, new OutboundMessage(full, "plain", Map.of(), ""));
            } catch (GcpDeliveryException e) {
                unkeyed = e;
            }
            assertThat(unkeyed)
                    .as("the unkeyed message to a deleted topic fails")
                    .isNotNull();
            assertThat(unkeyed.getMessage()).contains("NOT_FOUND").doesNotContain("no answer");
            for (int i = 0; i < keyed.size(); i++) {
                assertOwnFailure(
                        failureOf(keyed.get(i)),
                        "keyed message " + i + ", after "
                                + Duration.ofNanos(System.nanoTime() - start).toMillis() + " ms");
            }
            assertThat(executor.heldUp.get()).isPositive();
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        } finally {
            connection.close();
            executor.shutdownNow();
        }
    }

    @Test
    void closingTheConnectionInsideTheWindowGivesEveryMessageAnOutcome() throws Exception {
        String topic = EmulatorSupport.createTopic("race-close");
        HoldingExecutor executor = new HoldingExecutor();
        GcpConnection connection = connection(executor);
        try {
            MessageSender sender = new MessageSender(DeliveryFailureHandler.logging());
            String full = connection.topic(topic).toString();
            assertThat(sender.sendNow(connection, new OutboundMessage(full, "warmup", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();
            EmulatorSupport.deleteTopic(topic);

            List<CompletableFuture<PublishResult>> sent = burst(sender, connection, full, "key", "m", 4);
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (executor.heldUp.get() == 0 && System.nanoTime() < deadline) {
                Thread.sleep(5);
            }
            assertThat(executor.heldUp.get()).as("the window is open").isPositive();
            connection.close();

            long start = System.nanoTime();
            for (int i = 0; i < sent.size(); i++) {
                Throwable failure = failureOf(sent.get(i));
                // either its own failure (it was answered before the close) or a loud report of the close: never
                // a success and never silence
                assertThat(failure).as("message m" + i).isInstanceOf(GcpDeliveryException.class);
                assertThat(failure.getMessage()).as("message m" + i).isNotBlank();
            }
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        } finally {
            connection.close();
            executor.shutdownNow();
        }
    }
}
