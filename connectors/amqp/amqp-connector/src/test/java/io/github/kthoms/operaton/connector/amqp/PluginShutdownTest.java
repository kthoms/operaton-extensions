/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.amqp.consumer.AmqpProcessConsumer;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that publishes: the plugin must hold no lock while
 * it waits for the handler, so the brokers stay available to the other threads (and to the handler, which needs them to
 * finish) and closing ends as soon as the handler does, not after the shutdown timeout.
 */
class PluginShutdownTest {

    static final AmqpConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-publish.bpmn")
    void closeWhileAHandlerPublishesKeepsTheBrokersAvailableAndFinishesLongBeforeTheShutdownTimeout() throws Exception {
        BlockingDelegate.reset();
        String target = RabbitBroker.queue("shutdown-target");
        String inbound = RabbitBroker.queue("shutdown-in");
        PLUGIN.setShutdownTimeoutMillis(60_000);
        PLUGIN.setSubscriptions(List.of(AmqpSubscription.builder("shutdown")
                .queue(inbound)
                .startProcess("blocked-publish")
                .variable("routingKey", "const:" + target)
                .variable("payload", "body")
                .variable("exchange", "const:")
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        AmqpProcessConsumer consumer = PLUGIN.getConsumers().get(0);

        RabbitBroker.publishToQueue(inbound, "{\"hello\":\"world\"}");
        assertThat(BlockingDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is 60 s: a close that waits for the handler holding a lock would block these calls
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConsumers().isEmpty());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(PLUGIN.getBrokers()).isNotNull();
            assertThat(PLUGIN.getPublishDelegate()).isNotNull();
        });
        assertThat(closer.isAlive()).as("close() waits for the handler").isTrue();
        BlockingDelegate.release.countDown();
        closer.join(30_000);

        assertThat(closer.isAlive()).as("close() still waiting after 30 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(50));
        assertThat(consumer.isRunning()).isFalse();
        // a closed plugin never builds new brokers
        assertThatThrownBy(PLUGIN::getBrokers)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its publish went out before the brokers closed
        assertThat(RabbitBroker.await(target, 1, Duration.ofSeconds(30)))
                .singleElement()
                .satisfies(m -> assertThat(m.body()).contains("hello"));
    }
}
