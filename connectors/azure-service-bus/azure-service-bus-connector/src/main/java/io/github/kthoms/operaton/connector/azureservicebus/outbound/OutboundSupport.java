/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.outbound;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Params;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Values;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/** What the send action needs besides the message: process properties, explicit properties, delivery. */
final class OutboundSupport {

    private OutboundSupport() {}

    /** Application property with the process instance id. */
    static final String PROPERTY_PROCESS_INSTANCE_ID = "operaton-process-instance-id";

    static final String PROPERTY_PROCESS_DEFINITION_ID = "operaton-process-definition-id";
    static final String PROPERTY_BUSINESS_KEY = "operaton-business-key";
    static final String PROPERTY_ACTIVITY_ID = "operaton-activity-id";

    /**
     * The application properties of a call: the {@code operaton-*} process properties (unless {@code
     * processProperties} is false or there is no execution), then the explicit {@code properties} map, which wins on a
     * name clash.
     */
    static Map<String, String> properties(Params params, DelegateExecution execution) {
        Map<String, String> properties = new LinkedHashMap<>();
        if (execution != null && params.bool(ServiceBusSendAction.PROCESS_PROPERTIES, true)) {
            addIfPresent(properties, PROPERTY_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(properties, PROPERTY_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(properties, PROPERTY_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(properties, PROPERTY_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        Map<?, ?> explicit = params.map(ServiceBusSendAction.PROPERTIES);
        if (explicit != null) {
            for (Map.Entry<?, ?> entry : explicit.entrySet()) {
                String name = Values.toText(entry.getKey());
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("message property names must not be blank");
                }
                String value = Values.toText(entry.getValue());
                if (value == null) {
                    throw new IllegalArgumentException("a message property has no value");
                }
                properties.put(name, value);
            }
        }
        return properties;
    }

    private static void addIfPresent(Map<String, String> properties, String name, String value) {
        if (value != null && !value.isEmpty()) {
            properties.put(name, value);
        }
    }

    /**
     * Sends the message now or registers it to be sent after the commit, according to the delivery mode.
     *
     * @return what happened
     */
    static SendOutcome deliver(
            MessageSender sender, AzureConnection connection, OutboundMessage message, DeliveryMode mode) {
        if (mode == DeliveryMode.IMMEDIATE) {
            SendResult result = sender.sendNow(connection, message);
            return new SendOutcome(mode, message.destination().toString(), result.messageId(), true);
        }
        sender.sendAfterCommit(connection, message);
        return new SendOutcome(mode, message.destination().toString(), message.messageId(), false);
    }
}
