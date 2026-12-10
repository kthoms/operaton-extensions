/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.azure.messaging.servicebus.ServiceBusReceivedMessage;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azureservicebus.inbound.ServiceBusProcessConsumer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin while a handler thread is inside an engine call that sends: the send needs the connection
 * registry, so closing must not hold a lock that the registry lookup needs, and the registry must outlive the handlers.
 */
class PluginShutdownTest {

    static final AzureServiceBusConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    @Deployment(resources = "bpmn/blocked-send.bpmn")
    void closeWhileAHandlerSendsFinishesLongBeforeTheShutdownTimeout() throws Exception {
        BlockingDelegate.reset();
        PLUGIN.setSubscriptions(List.of(InboundSubscription.builder("shutdown")
                .connection("azure")
                .queue("shutdown-in")
                .startProcess("blocked-send")
                .variable("queue", "const:shutdown-target")
                .variable("payload", "body")
                .build()));
        PLUGIN.startConsumers(engine.getProcessEngine());
        ServiceBusProcessConsumer consumer = PLUGIN.getConsumers().get(0);

        EmulatorSupport.sendToQueue("shutdown-in", "{\"hello\":\"world\"}");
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
        assertThatThrownBy(PLUGIN::getRegistry)
                .isInstanceOf(AzureServiceBusException.class)
                .hasMessageContaining("closed");
        // the handler finished its engine call and its send went out; its message was completed
        List<ServiceBusReceivedMessage> sent =
                EmulatorSupport.receiveFromQueue("shutdown-target", 1, Duration.ofSeconds(30));
        assertThat(sent)
                .singleElement()
                .satisfies(m -> assertThat(m.getBody().toString()).contains("hello"));
        assertThat(EmulatorSupport.queueStaysEmpty("shutdown-in", Duration.ofSeconds(12)))
                .isTrue();
    }
}
