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
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks while it subscribes (the proxy in front of the broker holds the request) must not block
 * the sender lookup, the delegate lookup or the status calls of the same plugin.
 */
class PluginSlowStartTest {

    static final PulsarBroker BROKER = PulsarBroker.start();
    static final HoldingProxy PROXY = proxy();
    static final PulsarConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static HoldingProxy proxy() {
        try {
            return new HoldingProxy(BROKER.serviceUrl());
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static PulsarConnectorPlugin plugin() {
        PulsarConnectorPlugin plugin = EngineSupport.plugin(PROXY.serviceUrl());
        plugin.setSubscriptions(List.of(InboundSubscription.builder("slow")
                .topics(PulsarBroker.topic("slowstart"))
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @AfterAll
    static void stop() throws Exception {
        PLUGIN.close();
        PROXY.close();
        BROKER.close();
    }

    @Test
    void theSenderLookupIsNotBlockedWhileAConsumerStarts() throws Exception {
        PROXY.hold.set(true);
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
        // the consumer is registered before it starts and the proxy holds its subscribe request: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> PROXY.connections() > 0);
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertThat(PLUGIN.getSender()).isNotNull();
            assertThat(PLUGIN.getProduceDelegate()).isNotNull();
            assertThat(PLUGIN.isHealthy()).isNotNull();
            assertThat(PLUGIN.getConsumerFailures()).isNotNull();
        });
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the subscribe go through: the start completes and the consumer stays registered
        PROXY.hold.set(false);
        starter.join(60_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isNull();
        assertThat(PLUGIN.getConsumers()).hasSize(1);
    }
}
