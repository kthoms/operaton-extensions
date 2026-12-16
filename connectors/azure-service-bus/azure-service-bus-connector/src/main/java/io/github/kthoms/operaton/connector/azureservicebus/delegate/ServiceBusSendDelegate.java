/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.delegate;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureservicebus.internal.LongText;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Values;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.SendOutcome;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.ServiceBusSendAction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Sends a message to a Service Bus queue or topic ({@code servicebus-send}); use as {@code
 * operaton:delegateExpression="${serviceBusSend}"} or {@code operaton:class}. It is the {@link JavaDelegate}
 * alternative to the connector and takes the same parameters, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}, which are local variables of the activity); other local variables are ignored. The
 * id the message carries is written as the process variable {@code <resultPrefix>MessageId} (a longer text than the
 * {@code string-variable-limit} as a JSON object value, see {@link LongText}); the prefix is the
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
        AzureConnectionRegistry connections = registry != null ? registry : AzureConnectionRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = connections.stringVariableLimit();
        Object given = parameters.get(ServiceBusSendAction.MESSAGE_ID);
        // the rule of ServiceBusSendAction (Params#text): null or blank after Values.toText generates an id
        String givenText = Values.toText(given);
        boolean generated = givenText == null || givenText.isBlank();
        SendOutcome outcome = ServiceBusSendAction.execute(connections, parameters, execution, false, message -> {
            if (generated) {
                refuseUnstorableMessageId(message, limit, configuration);
            }
        });
        Object custom = execution.getVariableLocal(RESULT_PREFIX);
        String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
        // CFG-9: an id the process supplied is its own input handed back, stored as it is (at most 128 characters, far
        // below the 4000 of a string variable); only an id the connector generated goes through LongText
        Object stored = generated ? LongText.textValue(outcome.messageId(), limit, configuration) : outcome.messageId();
        execution.setVariable(prefix + "MessageId", stored);
    }

    /**
     * The message id is the one text the delegate stores. An id the process supplied is stored as it is (CFG-9). An id
     * the connector generated (a UUID of 36 characters) is known before the send and goes through {@link LongText}. A
     * send must not fail while storing its result: the job would run again and send the message a second time. So
     * when a generated id is longer than the {@code string-variable-limit} and the engine cannot store a JSON object
     * value, the send is refused before it.
     */
    private static void refuseUnstorableMessageId(
            OutboundMessage message, int limit, ProcessEngineConfigurationImpl configuration) {
        if (message.messageId().length() > limit) {
            LongText.requireStorable(
                    configuration,
                    "servicebus-send",
                    "the message id has " + message.messageId().length() + " characters and the string-variable-limit"
                            + " is only " + limit,
                    message.messageId().length());
        }
    }
}
