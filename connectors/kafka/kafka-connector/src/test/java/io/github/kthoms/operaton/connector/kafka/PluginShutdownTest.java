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
import io.github.kthoms.operaton.connector.kafka.consumer.KafkaProcessConsumer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that sends: the plugin must hold no lock while it
 * waits for the handler, so the producer stays available to the other threads (and to the handler, which needs it to
 * finish) and closing ends as soon as the handler does, not after the shutdown timeout.
 */
class PluginShutdownTest {

    static final KafkaConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-produce.bpmn")
    void closeWhileAHandlerSendsKeepsTheProducerAvailableAndFinishesLongBeforeTheShutdownTimeout() throws Exception {
        BlockingDelegate.reset();
        String in = KafkaBroker.topic("shutdown-in");
        String out = KafkaBroker.topic("shutdown-out");
        PLUGIN.setShutdownTimeoutMillis(60_000);
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("shutdown")
                .topics(in)
                .startProcess("blocked-produce")
                .variable("topic", "const:" + out)
                .variable("payload", "value")
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        KafkaProcessConsumer consumer = PLUGIN.getConsumers().get(0);

        KafkaBroker.send(in, "k", "{\"hello\":\"world\"}");
        assertThat(BlockingDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is 60 s: a close that waits for the handler holding a lock would block these calls
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConsumers().isEmpty());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(PLUGIN.getSender()).isNotNull();
            assertThat(PLUGIN.getProduceDelegate()).isNotNull();
        });
        assertThat(closer.isAlive()).as("close() waits for the handler").isTrue();
        BlockingDelegate.release.countDown();
        closer.join(30_000);

        assertThat(closer.isAlive()).as("close() still waiting after 30 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(50));
        assertThat(consumer.isRunning()).isFalse();
        // a closed plugin never builds a new producer
        assertThatThrownBy(PLUGIN::getSender)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its send went out before the producer closed
        List<ConsumerRecord<String, String>> sent = KafkaBroker.awaitRecords(out, 1, Duration.ofSeconds(30));
        assertThat(sent).singleElement().satisfies(r -> assertThat(r.value()).contains("hello"));
    }
}
