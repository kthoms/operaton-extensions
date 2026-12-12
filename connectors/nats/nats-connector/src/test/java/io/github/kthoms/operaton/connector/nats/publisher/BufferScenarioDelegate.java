/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats.publisher;

import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.TransactionState;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Publishes (JetStream) to the subject {@code subject} after commit. With {@code earlierListenerThrows} another
 * COMMITTED listener registered before the publish throws first; with {@code fail} the delegate throws after the
 * publish (a rollback).
 */
public class BufferScenarioDelegate implements JavaDelegate {

    public static volatile NatsConnectorPlugin plugin;

    @Override
    public void execute(DelegateExecution execution) {
        if (Boolean.TRUE.equals(execution.getVariable("earlierListenerThrows"))) {
            Context.getCommandContext()
                    .getTransactionContext()
                    .addTransactionListener(TransactionState.COMMITTED, ctx -> {
                        throw new IllegalStateException("an earlier COMMITTED listener fails");
                    });
        }
        plugin.getServers()
                .get("main")
                .publisher()
                .sendAfterCommit(OutboundMessage.builder((String) execution.getVariable("subject"))
                        .text("x")
                        .jetStream(true)
                        .build());
        if (Boolean.TRUE.equals(execution.getVariable("fail"))) {
            throw new IllegalStateException("the process step fails");
        }
    }
}
