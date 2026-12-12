/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Sends to the topic in the variable {@code topic} through the plugin's sender, the way application code does (it asks
 * the plugin, not a captured reference): a handler thread that needs {@link PulsarConnectorPlugin#getSender()} while
 * the plugin is closing.
 */
public class PluginProduceDelegate implements JavaDelegate {

    public static volatile PulsarConnectorPlugin plugin;

    @Override
    public void execute(DelegateExecution execution) {
        plugin.getSender()
                .sendNow(OutboundMessage.builder((String) execution.getVariable("topic"))
                        .value("hello".getBytes(StandardCharsets.UTF_8))
                        .build());
    }
}
