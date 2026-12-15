/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.kthoms.operaton.connector.awssqssns.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.awssqssns.outbound.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * A consumer start that blocks in its queue lookup (an endpoint that accepts connections and never answers) must not
 * block the registry lookup or a send through another connection of the same plugin.
 */
class PluginSlowStartTest {

    static final HangingEndpoint HANGING = new HangingEndpoint();
    static final AwsSqsSnsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static AwsSqsSnsConnectorPlugin plugin() {
        AwsSqsSnsConnectorPlugin plugin = EngineSupport.plugin();
        AwsConnectionConfig slow = LocalStackSupport.connectionConfig();
        slow.setEndpoint(HANGING.url());
        plugin.setConnections(Map.of("aws", LocalStackSupport.connectionConfig(), "slow", slow));
        plugin.setDefaultConnection("aws");
        plugin.setSubscriptions(List.of(InboundSubscription.builder("slow")
                .connection("slow")
                .queue("never-answers")
                .startProcess("wait-task")
                .build()));
        return plugin;
    }

    @Test
    void aSendAndTheRegistryLookupAreNotBlockedWhileAConsumerStarts() throws Exception {
        String queue = LocalStackSupport.createQueue("slowstart");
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
        // the consumer is registered before it starts and the endpoint accepted the lookup: the start is blocked
        await().atMost(Duration.ofSeconds(30)).until(() -> PLUGIN.getConsumers().size() == 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> HANGING.accepted() > 0);
        assertThat(starter.isAlive()).isTrue();

        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            AwsConnection connection = PLUGIN.getRegistry().connection("aws");
            OutboundMessage message =
                    new OutboundMessage(OutboundMessage.Service.SQS, queue, "hello", null, Map.of(), null, null, null);
            assertThat(PLUGIN.getRegistry()
                            .sender()
                            .sendNow(connection, message)
                            .messageId())
                    .isNotBlank();
        });
        assertThat(starter.isAlive()).as("the start is still blocked").isTrue();
        assertThatThrownBy(() -> PLUGIN.startConsumers(engine.getProcessEngine()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already start");

        // let the blocked start fail: it ends within the client's own timeouts
        HANGING.close();
        starter.join(120_000);
        assertThat(starter.isAlive()).isFalse();
        assertThat(startFailure.get()).isInstanceOf(AwsSqsSnsException.class);
        PLUGIN.close();
    }
}
