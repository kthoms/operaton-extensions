/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.google.pubsub.v1.PubsubMessage;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.PubSubProcessConsumer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that publishes: the publish needs the
 * connection registry, so closing must not hold a lock that the registry lookup needs.
 */
class PluginShutdownTest {

    static final GcpPubSubConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-publish.bpmn")
    void closeWhileAHandlerPublishesFinishesLongBeforeTheShutdownTimeout() throws Exception {
        BlockingDelegate.reset();
        String target = EmulatorSupport.createTopic("shutdown-target");
        String targetSubscription = EmulatorSupport.createSubscription(target, "shutdown-target-sub", false);
        String inbound = EmulatorSupport.createTopic("shutdown-in");
        String inboundSubscription = EmulatorSupport.createSubscription(inbound, "shutdown-in-sub", false);
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("shutdown")
                .subscription(inboundSubscription)
                .startProcess("blocked-publish")
                .variable("topic", "const:" + target)
                .variable("payload", "body")
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        PubSubProcessConsumer consumer = PLUGIN.getConsumers().get(0);

        EmulatorSupport.publish(inbound, "{\"hello\":\"world\"}");
        assertThat(BlockingDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is the default 30 s: a close that waits for it fails the bound below
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> !consumer.isRunning());
        BlockingDelegate.release.countDown();
        closer.join(15_000);

        assertThat(closer.isAlive()).as("close() still waiting after 15 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(25));
        // a closed plugin never builds a new registry
        org.assertj.core.api.Assertions.assertThatThrownBy(PLUGIN::getRegistry)
                .isInstanceOf(GcpPubSubException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its publish went out
        List<PubsubMessage> published = EmulatorSupport.pull(targetSubscription, 1, Duration.ofSeconds(20));
        assertThat(published)
                .singleElement()
                .satisfies(m -> assertThat(m.getData().toStringUtf8()).contains("hello"));
    }
}
