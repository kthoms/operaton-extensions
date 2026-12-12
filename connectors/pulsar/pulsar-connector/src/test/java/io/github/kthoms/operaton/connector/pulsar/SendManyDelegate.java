/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar;

import io.github.kthoms.operaton.connector.pulsar.producer.OutboundMessage;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/** Publishes {@code count} messages to {@code <prefix>-<n>} after commit, all in the one engine transaction. */
public class SendManyDelegate implements JavaDelegate {

    public static volatile PulsarConnectorPlugin plugin;

    @Override
    public void execute(DelegateExecution execution) {
        String prefix = (String) execution.getVariable("prefix");
        int count = ((Number) execution.getVariable("count")).intValue();
        for (int i = 1; i <= count; i++) {
            plugin.getSender()
                    .sendAfterCommit(OutboundMessage.builder(prefix + "-" + i)
                            .value("x".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                            .build());
        }
    }
}
