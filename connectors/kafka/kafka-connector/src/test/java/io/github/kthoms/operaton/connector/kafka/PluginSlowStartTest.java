/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.kafka.consumer.InboundSubscription;
import io.github.kthoms.operaton.connector.kafka.producer.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.consumer.ConsumerInterceptor;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks inside the Kafka client (a consumer interceptor that waits in its constructor phase, which
 * is where the client does network and name-resolution work) must not block a send through the plugin's producer, and
 * a stop that arrives meanwhile ends the start early.
 */
class PluginSlowStartTest {

    static final CountDownLatch IN_CLIENT = new CountDownLatch(1);
    static final CountDownLatch PROCEED = new CountDownLatch(1);

    /** A real Kafka client extension point, called while the consumer is built: it holds the start. */
    public static class HoldingInterceptor implements ConsumerInterceptor<byte[], byte[]> {
        @Override
        public ConsumerRecords<byte[], byte[]> onConsume(ConsumerRecords<byte[], byte[]> records) {
            return records;
        }

        @Override
        public void onCommit(Map<TopicPartition, OffsetAndMetadata> offsets) {}

        @Override
        public void close() {}

        @Override
        public void configure(Map<String, ?> configs) {
            IN_CLIENT.countDown();
            try {
                PROCEED.await(120, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static final KafkaConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static KafkaConnectorPlugin plugin() {
        KafkaConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setSubscriptions(List.of(
                InboundSubscription.builder("slow")
                        .topics(KafkaBroker.topic("slowstart"))
                        .startProcess("wait-task")
                        .consumerProperty("interceptor.classes", HoldingInterceptor.class.getName())
                        .build(),
                InboundSubscription.builder("never-created")
                        .topics(KafkaBroker.topic("slowstart2"))
                        .startProcess("wait-task")
                        .build()));
        return plugin;
    }

    @Test
    void aSendAndTheLookupsAreNotBlockedWhileAConsumerStartsAndAStopEndsTheStartEarly() throws Exception {
        String topic = KafkaBroker.topic("slowstart-send");
        AtomicReference<Throwable> startFailure = new AtomicReference<>();
        Thread starter = new Thread(
                () -> {
                    try {
                        PLUGIN.startConsumers(engine.getProcessEngine());
                    } catch (RuntimeException e) {
                        startFailure.set(e);
                    }
                },
                "test-starter");
        starter.setDaemon(true);
        starter.start();
        // the consumer is registered before it starts, and the client is held inside its construction
        assertThat(IN_CLIENT.await(30, TimeUnit.SECONDS)).isTrue();
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(PLUGIN.getSender()).isNotNull();
            assertThat(PLUGIN.getProduceDelegate()).isNotNull();
            assertThat(PLUGIN.getSender()
                            .sendNow(OutboundMessage.builder(topic).build())
                            .offset())
                    .isZero();
        });
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        // the first start is still running: a second one is refused
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already starting");

        // stopping while the start runs: the list is cleared at once, although the consumer is held in its start
        Thread stopper = new Thread(PLUGIN::stopConsumers, "test-stopper");
        stopper.setDaemon(true);
        stopper.start();
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().isEmpty());
        assertThat(starter.isAlive()).isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already starting");

        PROCEED.countDown();
        starter.join(60_000);
        stopper.join(60_000);

        assertThat(starter.isAlive()).isFalse();
        assertThat(stopper.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(IllegalStateException.class).hasMessageContaining("stopped while");
        // the second consumer was never created, and nothing is left running
        assertThat(PLUGIN.getConsumers()).isEmpty();
        PLUGIN.close();
    }
}
