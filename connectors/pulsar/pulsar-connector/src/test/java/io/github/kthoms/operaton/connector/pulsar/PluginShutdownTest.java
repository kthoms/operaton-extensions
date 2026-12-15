/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.pulsar.client.api.Message;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that sends through the plugin: the send needs
 * {@code getSender()}, so closing must not hold a lock that the lookup needs.
 */
class PluginShutdownTest {

    static final PulsarBroker BROKER = PulsarBroker.start();
    static final PulsarConnectorPlugin PLUGIN = EngineSupport.plugin(BROKER.serviceUrl());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closeBroker() {
        BROKER.close();
    }

    @Test
    @Deployment(resources = "bpmn/blocked-publish.bpmn")
    void closeWhileAHandlerSendsDoesNotBlockTheLookupAndTheSendGoesOut() throws Exception {
        BlockingDelegate.reset();
        PluginProduceDelegate.plugin = PLUGIN;
        String inbound = PulsarBroker.topic("shutdown-in");
        String target = PulsarBroker.topic("shutdown-target");
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("shutdown")
                .topics(inbound)
                .startProcess("blocked-publish")
                .variable("topic", "const:" + target)
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());

        BROKER.send(inbound, "k", "{\"hello\":\"world\"}");
        assertThat(BlockingDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is the default 15 s: the handler is released only after close() is under way
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConsumers().isEmpty());
        // close() is waiting for the handler now; the lookup the handler needs must not wait for close()
        assertTimeoutPreemptively(
                Duration.ofSeconds(5), () -> assertThat(PLUGIN.getSender()).isNotNull());
        BlockingDelegate.release.countDown();
        closer.join(25_000);

        assertThat(closer.isAlive()).as("close() still waiting after 25 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(14));
        // a closed plugin never builds a new sender
        assertThatThrownBy(PLUGIN::getSender)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its send went out
        List<Message<byte[]>> sent = BROKER.read(target, Duration.ofSeconds(5));
        assertThat(sent)
                .singleElement()
                .satisfies(m -> assertThat(PulsarBroker.text(m)).isEqualTo("hello"));
    }
}
