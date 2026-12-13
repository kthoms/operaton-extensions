/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.broker.JmsBroker;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import jakarta.jms.JMSContext;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** A broker that owns its dispatcher still closes its connection when an Error of a failure handler ends the drain. */
class OwnedBrokerCloseTest {

    static final StuckBroker STUCK = new StuckBroker();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(plugin());

    private static JmsConnectorPlugin plugin() {
        JmsConnectorPlugin plugin = new JmsConnectorPlugin();
        plugin.setBrokers(
                Map.of("main", BrokerConfig.builder("main", STUCK.factory()).build()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterAll
    static void stop() {
        STUCK.close();
    }

    @Test
    void theBrokerIsClosedAlthoughTheDrainThrewAnError() {
        JmsBroker broker =
                new JmsBroker(BrokerConfig.builder("own", STUCK.factory()).build(), (message, failure) -> {
                    FAILED.add(message.destination());
                    if (failure.getMessage().contains("engine shut down")) {
                        throw new InternalError("handler broke");
                    }
                });
        // the first send is stuck on the broker, the others wait for the only sender thread: they are abandoned when
        // the default dispatcher gives up after its default shutdown timeout (10 s)
        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            for (int i = 1; i <= 3; i++) {
                broker.publisher()
                        .sendAfterCommit(
                                OutboundMessage.builder("own-" + i).text("x").build());
            }
            return null;
        });

        assertThatThrownBy(broker::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        assertThat(FAILED).contains("own-3");
        assertThatThrownBy(() -> broker.openSession(JMSContext.AUTO_ACKNOWLEDGE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("is closed");
    }
}
