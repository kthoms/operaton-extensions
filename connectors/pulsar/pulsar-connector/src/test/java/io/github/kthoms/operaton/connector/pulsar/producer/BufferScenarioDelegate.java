/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.producer;

import io.github.kthoms.operaton.connector.pulsar.PulsarConnectorPlugin;
import java.nio.charset.StandardCharsets;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Sends to the topic {@code topic} after commit. With {@code earlierListenerThrows} another COMMITTED listener
 * registered before the send throws first; with {@code fail} the delegate throws after the send (a rollback).
 */
public class BufferScenarioDelegate implements JavaDelegate {

    public static volatile PulsarConnectorPlugin plugin;

    @Override
    public void execute(DelegateExecution execution) {
        if (Boolean.TRUE.equals(execution.getVariable("earlierListenerThrows"))) {
            Context.getCommandContext()
                    .getTransactionContext()
                    .addTransactionListener(TransactionState.COMMITTED, ctx -> {
                        throw new IllegalStateException("an earlier COMMITTED listener fails");
                    });
        }
        plugin.getSender()
                .sendAfterCommit(OutboundMessage.builder((String) execution.getVariable("topic"))
                        .value("x".getBytes(StandardCharsets.UTF_8))
                        .build());
        if (Boolean.TRUE.equals(execution.getVariable("fail"))) {
            throw new IllegalStateException("the process step fails");
        }
    }
}
