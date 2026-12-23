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
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The client library reports the failure of a publish with an ordering key to the caller (here: the sender, which
 * resumes the key and publishes the next message of the key) before it has finished its own bookkeeping of that failure
 * on the thread that completed the call. A next message published inside that window was batched, skipped by the
 * library's batch alarm (the key still counted as in flight) and then never sent: it stalled until the sender's
 * watchdog gave up after {@code publish-timeout} + 2 s ("no answer from Pub/Sub") instead of reporting its own
 * failure. CI met the window by chance on a slow runner; this test opens it every time by holding up exactly that
 * thread after the library handed the failure over (the executor of the publisher is the one the client hands its
 * callbacks to).
 */
class OrderedPublishResumeRaceTest {

    /** How long the thread that completed a failed keyed publish is held up after handing the failure over. */
    private static final long HOLD_MILLIS = 500;

    /**
     * The publisher's executor; a task handed over from inside the library's failure callback of an ordered publish
     * holds up the handing thread, between the hand-over and the library's own "cancel what is queued on the key".
     */
    private static final class HoldingExecutor extends ScheduledThreadPoolExecutor {
        final AtomicInteger heldUp = new AtomicInteger();

        HoldingExecutor() {
            super(4, runnable -> {
                Thread thread = new Thread(runnable, "race-test-publisher");
                thread.setDaemon(true);
                return thread;
            });
        }

        @Override
        public void execute(Runnable command) {
            super.execute(command);
            if (insideOrderedFailureCallback()) {
                heldUp.incrementAndGet();
                try {
                    Thread.sleep(HOLD_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted while holding up the failure callback", e);
                }
            }
        }

        private static boolean insideOrderedFailureCallback() {
            return StackWalker.getInstance()
                    .walk(frames -> frames.anyMatch(frame -> frame.getClassName()
                                    .startsWith("com.google.cloud.pubsub.v1.SequentialExecutorService$CallbackExecutor")
                            && frame.getMethodName().equals("onFailure")));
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

    @Test
    void aMessagePublishedRightAfterTheFailureOfItsKeyReportsItsOwnFailureAtOnce() throws Exception {
        String topic = EmulatorSupport.createTopic("race");
        GcpConnectionConfig config = EmulatorSupport.connectionConfig();
        Duration publishTimeout = GcpConnectionConfig.MIN_PUBLISH_TIMEOUT;
        config.setPublishTimeout(publishTimeout);
        HoldingExecutor executor = new HoldingExecutor();
        GcpConnection connection = new GcpConnection(
                "gcp", config, builder -> builder.setExecutorProvider(FixedExecutorProvider.create(executor)));
        try {
            MessageSender sender = new MessageSender(DeliveryFailureHandler.logging());
            String full = connection.topic(topic).toString();
            assertThat(sender.sendNow(connection, new OutboundMessage(full, "warmup", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();

            EmulatorSupport.deleteTopic(topic);
            List<CompletableFuture<PublishResult>> sent = List.of(
                    sender.sendAsync(connection, new OutboundMessage(full, "m0", Map.of(), "key")),
                    sender.sendAsync(connection, new OutboundMessage(full, "m1", Map.of(), "key")),
                    sender.sendAsync(connection, new OutboundMessage(full, "m2", Map.of(), "key")));

            long start = System.nanoTime();
            for (int i = 0; i < sent.size(); i++) {
                Throwable failure = failureOf(sent.get(i));
                String where = "message m" + i + ", answered after "
                        + Duration.ofNanos(System.nanoTime() - start).toMillis() + " ms";
                assertThat(failure).as(where).isInstanceOf(GcpDeliveryException.class);
                // its own failure: never "no answer" (the watchdog), "not sent" (failed for the one ahead) or a bare
                // cancellation
                assertThat(failure.getMessage())
                        .as(where)
                        .contains("NOT_FOUND")
                        .doesNotContain("no answer")
                        .doesNotContain("not sent")
                        .doesNotContain("Cancellation");
            }
            // the window was opened: the failure callback of the library was held up at least once
            assertThat(executor.heldUp.get())
                    .as("the failure callback was never held up: google-cloud-pubsub no longer runs it in"
                            + " SequentialExecutorService$CallbackExecutor#onFailure, so this test must find the new"
                            + " frame that hands a keyed failure over")
                    .isPositive();
            // well inside the watchdog's publish-timeout + 2 s: a stalled message shows up here as well
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(publishTimeout);

            // the key is not left paused: once the topic exists again, the next message with the key is published
            EmulatorSupport.createTopicNamed(topic);
            assertThat(sender.sendNow(connection, new OutboundMessage(full, "after", Map.of(), "key"))
                            .messageId())
                    .isNotBlank();
        } finally {
            connection.close();
            executor.shutdownNow();
        }
    }
}
