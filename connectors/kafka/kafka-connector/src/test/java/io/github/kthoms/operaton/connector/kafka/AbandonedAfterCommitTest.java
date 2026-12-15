/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.kafka.producer.OutboundMessage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** Closing the plugin while sends are still queued reports every unsent record to the failure handler. */
@Deployment(resources = "bpmn/produce-connector.bpmn")
class AbandonedAfterCommitTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final KafkaConnectorPlugin PLUGIN = down();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static KafkaConnectorPlugin down() {
        KafkaConnectorPlugin plugin = new KafkaConnectorPlugin();
        plugin.setBootstrapServers("localhost:1");
        plugin.setProducerProperties(Map.of("max.block.ms", "20000"));
        plugin.setSendTimeoutMillis(20000);
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        plugin.setDeliveryFailureHandler(
                (OutboundMessage message,
                        io.github.kthoms.operaton.connector.kafka.producer.KafkaDeliveryException f) ->
                        FAILED.add(message.topic() + " | " + f.getMessage()));
        return plugin;
    }

    @Test
    void everyRecordStillQueuedAtShutdownIsReportedWithItsTopic() {
        for (String topic : List.of("q-1", "q-2", "q-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "produce-connector",
                            topic,
                            Variables.putValue("topic", topic).putValue("payload", "secret"));
        }

        PLUGIN.close();

        // the first is on its way (interrupted by the shutdown), the other two wait for the only sender thread
        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "engine shut down"));
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
