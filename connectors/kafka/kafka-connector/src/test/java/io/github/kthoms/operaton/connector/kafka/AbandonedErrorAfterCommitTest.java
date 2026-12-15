/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.kafka.producer.OutboundMessage;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * An Error thrown by the failure handler during close() skips neither the other abandoned messages nor the wait for
 * the interrupted running send; it is rethrown after them.
 */
@Deployment(resources = "bpmn/produce-connector.bpmn")
class AbandonedErrorAfterCommitTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();

    /** Records the report; the handler of the second event fails with an Error, as a broken handler may. */
    static void failAndThrow(String entry) {
        FAILED.add(entry);
        if (entry.contains("q-2") && entry.contains("engine shut down")) {
            throw new InternalError("handler broke");
        }
    }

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
                        failAndThrow(message.topic() + " | " + f.getMessage()));
        return plugin;
    }

    @Test
    void withAnErrorOfTheHandlerEveryRecordStillQueuedAtShutdownIsReportedWithItsTopic() {
        for (String topic : List.of("q-1", "q-2", "q-3")) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "produce-connector",
                            topic,
                            Variables.putValue("topic", topic).putValue("payload", "secret"));
        }

        assertThatThrownBy(PLUGIN::close).isInstanceOf(InternalError.class).hasMessage("handler broke");

        // the first is on its way (interrupted by the shutdown), the other two wait for the only sender thread
        assertThat(FAILED)
                .anySatisfy(f -> assertThat(f).contains("q-2", "engine shut down"))
                .anySatisfy(f -> assertThat(f).contains("q-3", "engine shut down"));
        // the Error of the handler for q-2 did not skip q-3: both are reported exactly once
        assertThat(FAILED).filteredOn(f -> f.contains("q-2")).hasSize(1);
        assertThat(FAILED).filteredOn(f -> f.contains("q-3")).hasSize(1);
        assertThat(FAILED).noneSatisfy(f -> assertThat(f).contains("secret"));
    }
}
