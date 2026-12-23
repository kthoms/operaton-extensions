/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.delegate;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnectionRegistry;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.LongText;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Params;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Values;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.EventHubsSendAction;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.OutboundMessage;
import io.github.kthoms.operaton.connector.azureeventhubs.outbound.SendOutcome;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Sends an event or a batch to an Event Hub ({@code eventhubs-send}); use as {@code
 * operaton:delegateExpression="${eventHubsSend}"} or {@code operaton:class}. It is the {@link JavaDelegate}
 * alternative to the connector and takes the same parameters, read from the service task's <em>input parameters</em>
 * ({@code operaton:inputOutput}, which are local variables of the activity); other local variables are ignored, except
 * that a local variable named like a credential or endpoint ({@link Params#CREDENTIAL_NAMES}: {@code password},
 * {@code connectionString}, ...) fails the task. For one
 * event the id it carries is written as the process variable {@code <resultPrefix>MessageId} (a longer text than the
 * {@code string-variable-limit} as a JSON object value, see {@link LongText}); for a batch the number of events is
 * written as {@code <resultPrefix>Count}. The prefix is the parameter {@code resultPrefix}, default {@code eventHubs}.
 * Parameters: see {@link EventHubsSendAction}.
 *
 * <pre>{@code
 * <serviceTask id="notify" operaton:delegateExpression="${eventHubsSend}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="eventHub">telemetry</operaton:inputParameter>
 *     <operaton:inputParameter name="message">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The no-argument constructor
 * finds the connections through the engine that runs the task.
 */
public class EventHubsSendDelegate implements JavaDelegate {

    private static final String RESULT_PREFIX = "resultPrefix";
    private static final String DEFAULT_PREFIX = "eventHubs";
    private static final List<String> PARAMETERS = parameters();

    private final AzureConnectionRegistry registry;

    /** Finds the connections through the engine that runs the task. */
    public EventHubsSendDelegate() {
        this.registry = null;
    }

    public EventHubsSendDelegate(AzureConnectionRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(EventHubsSendAction.PARAMETERS);
        names.add(RESULT_PREFIX);
        return List.copyOf(names);
    }

    @Override
    public void execute(DelegateExecution execution) {
        // a local variable named like a credential (password, connectionString, ...) is refused, not ignored: the
        // connection's credentials come from configuration only, and the model must not carry them
        Params.refuseCredentialNames(EventHubsSendAction.ID, execution.getVariableNamesLocal());
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        AzureConnectionRegistry connections = registry != null ? registry : AzureConnectionRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = connections.stringVariableLimit();
        Object given = parameters.get(EventHubsSendAction.MESSAGE_ID);
        // the rule of EventHubsSendAction (Params#text): null or blank after Values.toText generates an id
        String givenText = Values.toText(given);
        boolean generated = givenText == null || givenText.isBlank();
        SendOutcome outcome = EventHubsSendAction.execute(connections, parameters, execution, false, messages -> {
            if (generated && messages.size() == 1) {
                refuseUnstorableMessageId(messages.get(0), limit, configuration);
            }
        });
        Object custom = execution.getVariableLocal(RESULT_PREFIX);
        String prefix = custom == null || custom.toString().isBlank() ? DEFAULT_PREFIX : custom.toString();
        if (outcome.count() == 1) {
            // CFG-9: an id the process supplied is its own input handed back, stored as it is (at most 128 characters,
            // far below the 4000 of a string variable); only an id the connector generated goes through LongText
            Object stored =
                    generated ? LongText.textValue(outcome.messageId(), limit, configuration) : outcome.messageId();
            execution.setVariable(prefix + "MessageId", stored);
        } else {
            execution.setVariable(prefix + "Count", (long) outcome.count());
        }
    }

    /**
     * The message id is the one text the delegate stores. An id the process supplied is stored as it is (CFG-9). An id
     * the connector generated (a UUID of 36 characters) is known before the send and goes through {@link LongText}. A
     * send must not fail while storing its result: the job would run again and send the events a second time. So when a
     * generated id is longer than the {@code string-variable-limit} and the engine cannot store a JSON object value,
     * the send is refused before it.
     */
    private static void refuseUnstorableMessageId(
            OutboundMessage message, int limit, ProcessEngineConfigurationImpl configuration) {
        if (message.messageId().length() > limit) {
            LongText.requireStorable(
                    configuration,
                    "eventhubs-send",
                    "the message id has " + message.messageId().length() + " characters and the string-variable-limit"
                            + " is only " + limit,
                    message.messageId().length());
        }
    }
}
