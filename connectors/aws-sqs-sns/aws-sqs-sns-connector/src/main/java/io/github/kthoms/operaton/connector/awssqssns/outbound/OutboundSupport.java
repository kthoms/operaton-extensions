/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awssqssns.outbound;

import io.github.kthoms.operaton.connector.awssqssns.internal.Params;
import io.github.kthoms.operaton.connector.awssqssns.internal.Values;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/** What {@link SqsSendAction} and {@link SnsPublishAction} share: process attributes, explicit attributes, delivery. */
final class OutboundSupport {

    private OutboundSupport() {}

    /** Message attribute with the process instance id. */
    static final String ATTRIBUTE_PROCESS_INSTANCE_ID = "operaton-process-instance-id";

    static final String ATTRIBUTE_PROCESS_DEFINITION_ID = "operaton-process-definition-id";
    static final String ATTRIBUTE_BUSINESS_KEY = "operaton-business-key";
    static final String ATTRIBUTE_ACTIVITY_ID = "operaton-activity-id";

    /**
     * The attributes of a call: the {@code operaton-*} process attributes (unless {@code processAttributes} is false
     * or there is no execution), then the explicit {@code attributes} map, which wins on a name clash.
     */
    static Map<String, MessageAttribute> attributes(
            Params params, String attributesParameter, DelegateExecution execution) {
        Map<String, MessageAttribute> attributes = new LinkedHashMap<>();
        if (execution != null && params.bool(SqsSendAction.PROCESS_ATTRIBUTES, true)) {
            addIfPresent(attributes, ATTRIBUTE_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(attributes, ATTRIBUTE_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(attributes, ATTRIBUTE_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(attributes, ATTRIBUTE_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        Map<?, ?> explicit = params.map(attributesParameter);
        if (explicit != null) {
            for (Map.Entry<?, ?> entry : explicit.entrySet()) {
                String name = Values.toText(entry.getKey());
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("message attribute names must not be blank");
                }
                attributes.put(name, MessageAttribute.of(name, entry.getValue()));
            }
        }
        return attributes;
    }

    private static void addIfPresent(Map<String, MessageAttribute> attributes, String name, String value) {
        if (value != null && !value.isEmpty()) {
            attributes.put(name, MessageAttribute.string(value));
        }
    }

    /**
     * Sends or schedules the message according to the delivery mode.
     *
     * @return what happened
     */
    static SendOutcome deliver(
            MessageSender sender,
            io.github.kthoms.operaton.connector.awssqssns.AwsConnection connection,
            OutboundMessage message,
            DeliveryMode mode) {
        if (mode == DeliveryMode.IMMEDIATE) {
            return new SendOutcome(mode, message.destination(), sender.sendNow(connection, message));
        }
        sender.sendAfterCommit(connection, message);
        return new SendOutcome(mode, message.destination(), null);
    }
}
