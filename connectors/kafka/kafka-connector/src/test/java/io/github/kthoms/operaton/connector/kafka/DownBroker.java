/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kafka;

import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.kafka.producer.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.kafka.producer.KafkaDeliveryException;
import io.github.kthoms.operaton.connector.kafka.producer.OutboundMessage;
import java.util.List;
import java.util.Map;

/** A plugin for a broker that is down (every send takes about three seconds to fail), in {@code THROW} mode. */
final class DownBroker {

    private DownBroker() {}

    /**
     * One sender thread and a queue of one. {@code failed}, {@code rejected} and {@code handlerThrew} receive the topic
     * of every record that was reported through {@code onFailure}, through {@code onRejected}, and whose
     * {@code onFailure} threw.
     */
    static KafkaConnectorPlugin plugin(List<String> failed, List<String> rejected, List<String> handlerThrew) {
        KafkaConnectorPlugin plugin = new KafkaConnectorPlugin();
        plugin.setBootstrapServers("localhost:1");
        plugin.setProducerProperties(Map.of("max.block.ms", "3000"));
        plugin.setSendTimeoutMillis(4000);
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        DeliveryFailureHandler throwing = DeliveryFailureMode.THROW.handler();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, KafkaDeliveryException failure) {
                failed.add(message.topic());
                try {
                    throwing.onFailure(message, failure);
                } catch (RuntimeException e) {
                    handlerThrew.add(message.topic());
                    throw e;
                }
            }

            @Override
            public void onRejected(OutboundMessage message, KafkaDeliveryException failure) {
                rejected.add(message.topic());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }
}
