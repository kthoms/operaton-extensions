/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.delegate;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnectionRegistry;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.PubSubPublishAction;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Publishes a message to a Pub/Sub topic ({@code pubsub-publish}); use as {@code
 * operaton:delegateExpression="${pubsubPublish}"} or {@code operaton:class}. It is the {@link JavaDelegate}
 * alternative to the connector and takes the same parameters, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}, which are local variables of the activity); other local variables are ignored. For
 * {@code deliveryMode = IMMEDIATE} the message id is written as the process variable {@code <resultPrefix>MessageId};
 * the prefix is the parameter {@code resultPrefix}, default {@code pubsub}. After-commit publishes have no result.
 * Parameters: see {@link PubSubPublishAction}.
 *
 * <pre>{@code
 * <serviceTask id="notify" operaton:delegateExpression="${pubsubPublish}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="topic">order-events</operaton:inputParameter>
 *     <operaton:inputParameter name="message">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument constructor
 * finds the connections through the engine that runs the task.
 */
public class PubSubPublishDelegate implements JavaDelegate {

    private static final String RESULT_PREFIX = "resultPrefix";
    private static final String DEFAULT_PREFIX = "pubsub";
    private static final List<String> PARAMETERS = parameters();

    private final GcpConnectionRegistry registry;

    /** Finds the connections through the engine that runs the task. */
    public PubSubPublishDelegate() {
        this.registry = null;
    }

    public PubSubPublishDelegate(GcpConnectionRegistry registry) {
        this.registry = java.util.Objects.requireNonNull(registry, "registry");
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(PubSubPublishAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        SendOutcome outcome = PubSubPublishAction.execute(
                registry != null ? registry : GcpConnectionRegistry.current(), parameters, execution, false);
        if (outcome.result() != null) {
            Object custom = execution.getVariableLocal(RESULT_PREFIX);
            String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
            execution.setVariable(prefix + "MessageId", outcome.result().messageId());
        }
    }
}
