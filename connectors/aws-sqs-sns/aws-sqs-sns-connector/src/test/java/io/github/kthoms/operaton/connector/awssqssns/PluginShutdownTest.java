/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.inbound.SqsProcessConsumer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import software.amazon.awssdk.services.sqs.model.Message;

/**
 * Closing the plugin while a handler thread is inside an engine call that sends: the send needs the connection
 * registry (the connector looks it up through the plugin), so closing must not hold a lock that the registry lookup
 * needs, and the registry must outlive the handlers.
 */
class PluginShutdownTest {

    static final AwsSqsSnsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-send.bpmn")
    void closeWhileAHandlerSendsFinishesLongBeforeTheShutdownTimeout() throws Exception {
        BlockingDelegate.reset();
        String target = LocalStackSupport.createQueue("shutdown-target");
        String inbound = LocalStackSupport.createQueue("shutdown-in");
        PLUGIN.setShutdownTimeoutMillis(60_000);
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("shutdown")
                .connection("aws")
                .queue(inbound)
                .startProcess("blocked-send")
                .variable("queue", "const:" + target)
                .variable("payload", "body")
                .waitTime(Duration.ofSeconds(1))
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        SqsProcessConsumer consumer = PLUGIN.getConsumers().get(0);

        LocalStackSupport.sqs().sendMessage(b -> b.queueUrl(inbound).messageBody("{\"hello\":\"world\"}"));
        assertThat(BlockingDelegate.entered.await(30, TimeUnit.SECONDS)).isTrue();

        // the shutdown timeout is 60 s: a close that waits for the handler while it holds a lock fails the bound below
        Thread closer = new Thread(PLUGIN::close, "test-closer");
        long start = System.nanoTime();
        closer.start();
        await().atMost(Duration.ofSeconds(10)).until(() -> PLUGIN.getConsumers().isEmpty());
        BlockingDelegate.release.countDown();
        closer.join(30_000);

        assertThat(closer.isAlive()).as("close() still waiting after 30 s").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(50));
        assertThat(consumer.isRunning()).isFalse();
        // a closed plugin never builds a new registry
        assertThatThrownBy(PLUGIN::getRegistry)
                .isInstanceOf(AwsSqsSnsException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its send went out
        List<Message> sent = LocalStackSupport.drain(target, 1);
        assertThat(sent).singleElement().satisfies(m -> assertThat(m.body()).contains("hello"));
    }
}
