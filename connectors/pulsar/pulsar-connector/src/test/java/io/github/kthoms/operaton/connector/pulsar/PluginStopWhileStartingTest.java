/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.pulsar.consumer.InboundSubscription;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * {@code stopConsumers} while {@code startConsumers} is in its loop: the loop stops early (no later consumer is
 * started), and no second start is accepted while the first one is still running.
 */
class PluginStopWhileStartingTest {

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
        plugin.setSubscriptions(List.of(
                InboundSubscription.builder("first")
                        .topics(PulsarBroker.topic("stopstart1"))
                        .startProcess("wait-task")
                        .build(),
                InboundSubscription.builder("second")
                        .topics(PulsarBroker.topic("stopstart2"))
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
    void stopDuringStartEndsTheStartEarlyAndASecondStartIsRefusedWhileItRuns() throws Exception {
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
        // the first consumer is registered and blocked in its subscribe behind the proxy
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> PROXY.connections() > 0);

        Thread stopper = new Thread(PLUGIN::stopConsumers, "test-stopper");
        stopper.setDaemon(true);
        stopper.start();
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().isEmpty());
        assertThat(starter.isAlive()).isTrue();

        // the first start is still running: no second start, although the stop already cleared the list
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already starting");

        PROXY.hold.set(false);
        starter.join(60_000);
        stopper.join(60_000);

        assertThat(starter.isAlive()).isFalse();
        assertThat(stopper.isAlive()).isFalse();
        assertThat(startFailure.get())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("stopped while")
                .hasMessageContaining("remaining ones are not started");
        // the second consumer was never started, and nothing is left running
        assertThat(PLUGIN.getConsumers()).isEmpty();
    }
}
