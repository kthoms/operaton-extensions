/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.connector;

import io.github.kthoms.operaton.connector.amqp.broker.AmqpBrokers;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that publishes a message to RabbitMQ; the alternative to the {@code amqp-publish} connector
 * with the same parameters, given as <em>input parameters</em> of the service task (local variables of the
 * activity), which keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${amqpPublish}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="exchange">payments</operaton:inputParameter>
 *     <operaton:inputParameter name="routingKey">payment.completed</operaton:inputParameter>
 *     <operaton:inputParameter name="body">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * For {@code deliveryMode = IMMEDIATE} the activity gets the local variable {@code amqpConfirmed}. See
 * {@link PublishAction} for the parameters. Thread-safe: immutable apart from the thread-safe brokers.
 */
public class AmqpPublishDelegate implements JavaDelegate {

    private final AmqpBrokers brokers;

    public AmqpPublishDelegate(AmqpBrokers brokers) {
        this.brokers = Objects.requireNonNull(brokers, "brokers");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PublishAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        PublishAction.Outcome outcome = PublishAction.execute(brokers, parameters, execution);
        if (outcome.confirmed()) {
            execution.setVariableLocal("amqpConfirmed", true);
        }
    }
}
