/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.connector;

import io.github.kthoms.operaton.connector.pulsar.producer.ProduceAction;
import io.github.kthoms.operaton.connector.pulsar.producer.PulsarMessageSender;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that sends a message to Pulsar; the alternative to the {@code pulsar-produce} connector with
 * the same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${pulsarProduce}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="topic">order-confirmed</operaton:inputParameter>
 *     <operaton:inputParameter name="key">${execution.processBusinessKey}</operaton:inputParameter>
 *     <operaton:inputParameter name="value">${confirmation}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * For {@code deliveryMode = IMMEDIATE} the activity gets the local variable {@code sentMessageId}, which output
 * parameters can map out. See {@link ProduceAction} for the parameters. Thread-safe: immutable apart from the
 * thread-safe sender.
 */
public class PulsarProduceDelegate implements JavaDelegate {

    private final PulsarMessageSender sender;

    public PulsarProduceDelegate(PulsarMessageSender sender) {
        this.sender = Objects.requireNonNull(sender, "sender");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : ProduceAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ProduceAction.Outcome outcome = ProduceAction.execute(sender, parameters, execution);
        if (outcome.result() != null) {
            execution.setVariableLocal("sentMessageId", outcome.result().messageId());
        }
    }
}
