/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import io.github.kthoms.operaton.connector.azureeventhubs.AzureConnection;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Params;
import io.github.kthoms.operaton.connector.azureeventhubs.internal.Values;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/** What the send action needs besides the events: process properties, explicit properties, delivery. */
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
        if (execution != null && params.bool(EventHubsSendAction.PROCESS_PROPERTIES, true)) {
            addIfPresent(properties, PROPERTY_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(properties, PROPERTY_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(properties, PROPERTY_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(properties, PROPERTY_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        Map<?, ?> explicit = params.map(EventHubsSendAction.PROPERTIES);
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
     * Sends the events now or registers them to be sent after the commit, according to the delivery mode.
     *
     * @return what happened
     */
    static SendOutcome deliver(
            MessageSender sender, AzureConnection connection, List<OutboundMessage> messages, DeliveryMode mode) {
        List<String> ids = messages.stream().map(OutboundMessage::messageId).toList();
        String destination = messages.get(0).destination();
        if (mode == DeliveryMode.IMMEDIATE) {
            sender.sendNow(connection, messages);
            return new SendOutcome(mode, destination, ids, true);
        }
        sender.sendAfterCommit(connection, messages);
        return new SendOutcome(mode, destination, ids, false);
    }
}
