/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka.producer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.Cluster;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.Test;

/** An Error of the failure handler during the drain must neither skip the producer's close nor hide behind it. */
class KafkaRecordSenderCloseTest {

    /** A producer whose close can be made to fail, as a broken client may. */
    private static final class Producer extends MockProducer<byte[], byte[]> {
        private final Error closeFailure;

        Producer(Error closeFailure) {
            super(Cluster.empty(), true, null, new ByteArraySerializer(), new ByteArraySerializer());
            this.closeFailure = closeFailure;
        }

        @Override
        public void close(Duration timeout) {
            super.close(timeout);
            if (closeFailure != null) {
                throw closeFailure;
            }
        }
    }

    private static KafkaRecordSender senderWithAnAbandonedRecordThatBreaksItsHandler(Producer producer)
            throws InterruptedException {
        KafkaRecordSender sender = new KafkaRecordSender(
                producer,
                Duration.ofSeconds(1),
                (message, failure) -> {},
                new AfterCommitDispatcher(1, 10, Duration.ofMillis(200)));
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        sender.dispatcher().submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                running.countDown();
                try {
                    never.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public String description() {
                return "running";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {}
        });
        running.await();
        sender.dispatcher().submit(new AfterCommitDispatcher.Task() {
            @Override
            public void run() {}

            @Override
            public String description() {
                return "queued";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {
                throw new InternalError("handler broke");
            }
        });
        return sender;
    }

    @Test
    void theProducerIsClosedAlthoughTheDrainThrewAnError() throws Exception {
        Producer producer = new Producer(null);
        KafkaRecordSender sender = senderWithAnAbandonedRecordThatBreaksItsHandler(producer);

        assertThatThrownBy(sender::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        assertThat(producer.closed()).isTrue();
    }

    @Test
    void anErrorOfTheProducerCloseDoesNotHideTheErrorOfTheDrain() throws Exception {
        LinkageError closeFailure = new LinkageError("close broke");
        Producer producer = new Producer(closeFailure);
        KafkaRecordSender sender = senderWithAnAbandonedRecordThatBreaksItsHandler(producer);

        assertThatThrownBy(sender::close)
                .isInstanceOf(InternalError.class)
                .hasMessage("handler broke")
                .hasSuppressedException(closeFailure);
    }
}
