/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.consumer.AmqpSubscription;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks while it connects (a broker that accepts connections and never answers the AMQP
 * handshake) must not block the broker lookup or a publish through another broker of the same plugin.
 */
class PluginSlowStartTest {

    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final AmqpConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AmqpConnectorPlugin plugin() {
        AmqpConnectorPlugin plugin = EngineSupport.plugin();
        BrokerConfig slow = BrokerConfig.builder("slow")
                .host("localhost")
                .port(HANGING.port())
                .connectionTimeout(Duration.ofSeconds(5))
                .build();
        plugin.setBrokers(Map.of("main", RabbitBroker.config("main"), "slow", slow));
        plugin.setDefaultBroker("main");
        plugin.setSubscriptions(List.of(AmqpSubscription.builder("slow")
                .broker("slow")
                .queue("never-answers")
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @Test
    void aPublishAndTheBrokerLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
        String queue = RabbitBroker.queue("slowstart");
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
        // the consumer is registered before it starts and the broker accepted the connection: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> HANGING.accepted() > 0);
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            PLUGIN.getBrokers()
                    .get("main")
                    .publisher()
                    .sendNow(OutboundMessage.builder().routingKey(queue).build());
        });
        assertThat(RabbitBroker.await(queue, 1, Duration.ofSeconds(10))).hasSize(1);
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the blocked start fail: it ends within the client's own timeouts
        HANGING.close();
        starter.join(60_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(RuntimeException.class);
        PLUGIN.close();
    }
}
