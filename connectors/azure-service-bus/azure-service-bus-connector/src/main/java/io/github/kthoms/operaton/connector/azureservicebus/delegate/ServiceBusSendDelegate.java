/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.delegate;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.ServiceBusSendAction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Sends a message to a Service Bus queue or topic ({@code servicebus-send}); use as {@code
 * operaton:delegateExpression="${serviceBusSend}"} or {@code operaton:class}. It is the {@link JavaDelegate}
 * alternative to the connector and takes the same parameters, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}, which are local variables of the activity); other local variables are ignored. The
 * id the message carries is written as the process variable {@code <resultPrefix>MessageId}; the prefix is the
 * parameter {@code resultPrefix}, default {@code serviceBus}.
 * Parameters: see {@link ServiceBusSendAction}.
 *
 * <pre>{@code
 * <serviceTask id="notify" operaton:delegateExpression="${serviceBusSend}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="queue">order-events</operaton:inputParameter>
 *     <operaton:inputParameter name="message">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument constructor
 * finds the connections through the engine that runs the task.
 */
public class ServiceBusSendDelegate implements JavaDelegate {

    private static final String RESULT_PREFIX = "resultPrefix";
    private static final String DEFAULT_PREFIX = "serviceBus";
    private static final List<String> PARAMETERS = parameters();

    private final AzureConnectionRegistry registry;

    /** Finds the connections through the engine that runs the task. */
    public ServiceBusSendDelegate() {
        this.registry = null;
    }

    public ServiceBusSendDelegate(AzureConnectionRegistry registry) {
        this.registry = java.util.Objects.requireNonNull(registry, "registry");
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(ServiceBusSendAction.PARAMETERS);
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
        SendOutcome outcome = ServiceBusSendAction.execute(
                registry != null ? registry : AzureConnectionRegistry.current(), parameters, execution, false);
        Object custom = execution.getVariableLocal(RESULT_PREFIX);
        String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
        execution.setVariable(prefix + "MessageId", outcome.messageId());
    }
}
