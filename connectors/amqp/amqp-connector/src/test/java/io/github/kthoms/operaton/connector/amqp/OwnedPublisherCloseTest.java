/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBroker;
import io.github.kthoms.operaton.connector.amqp.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.amqp.publisher.AmqpPublisher;
import io.github.kthoms.operaton.connector.amqp.publisher.OutboundMessage;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A publisher that owns its dispatcher still discards its channels when an Error of a failure handler ends the drain.
 */
class OwnedPublisherCloseTest {

    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(plugin());

    private static AmqpConnectorPlugin plugin() {
        AmqpConnectorPlugin plugin = new AmqpConnectorPlugin();
        plugin.setBrokers(Map.of("main", config()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    private static BrokerConfig config() {
        return BrokerConfig.builder("main")
                .host("localhost")
                .port(HANGING.port())
                .connectionTimeout(Duration.ofSeconds(60))
                .build();
    }

    @AfterAll
    static void stop() {
        HANGING.close();
    }

    @Test
    void thePublisherIsClosedAlthoughTheDrainThrewAnError() {
        AmqpBroker broker = new AmqpBroker(config(), (message, failure) -> {});
        AmqpPublisher publisher = new AmqpPublisher(broker, (message, failure) -> {
            FAILED.add(message.routingKey());
            if (failure.getMessage().contains("engine shut down")) {
                throw new InternalError("handler broke");
            }
        });
        // the first is stuck in the handshake, the others wait for the only sender thread: they are abandoned when
        // the default dispatcher gives up after its default shutdown timeout (10 s)
        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            for (int i = 1; i <= 5; i++) {
                publisher.sendAfterCommit(OutboundMessage.builder()
                        .exchange("")
                        .routingKey("q-" + i)
                        .body("x".getBytes(StandardCharsets.UTF_8))
                        .build());
            }
            return null;
        });

        assertThatThrownBy(publisher::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        assertThat(FAILED).contains("q-5");
        assertThatThrownBy(() -> publisher.sendNow(OutboundMessage.builder()
                        .exchange("")
                        .routingKey("after-close")
                        .body(new byte[0])
                        .build()))
                .hasMessageContaining("is closed");
        broker.close();
    }
}
