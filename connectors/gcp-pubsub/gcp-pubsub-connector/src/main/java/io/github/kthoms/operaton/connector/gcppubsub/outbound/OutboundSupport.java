/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.outbound;

import io.github.kthoms.operaton.connector.gcppubsub.GcpConnection;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Params;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Values;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/** What the publish action needs besides the message: process attributes, explicit attributes, delivery. */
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
    static Map<String, String> attributes(Params params, DelegateExecution execution) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (execution != null && params.bool(PubSubPublishAction.PROCESS_ATTRIBUTES, true)) {
            addIfPresent(attributes, ATTRIBUTE_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
            addIfPresent(attributes, ATTRIBUTE_PROCESS_DEFINITION_ID, execution.getProcessDefinitionId());
            addIfPresent(attributes, ATTRIBUTE_BUSINESS_KEY, execution.getProcessBusinessKey());
            addIfPresent(attributes, ATTRIBUTE_ACTIVITY_ID, execution.getCurrentActivityId());
        }
        Map<?, ?> explicit = params.map(PubSubPublishAction.ATTRIBUTES);
        if (explicit != null) {
            for (Map.Entry<?, ?> entry : explicit.entrySet()) {
                String name = Values.toText(entry.getKey());
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("message attribute names must not be blank");
                }
                String value = Values.toText(entry.getValue());
                if (value == null) {
                    throw new IllegalArgumentException("a message attribute has no value");
                }
                attributes.put(name, value);
            }
        }
        return attributes;
    }

    private static void addIfPresent(Map<String, String> attributes, String name, String value) {
        if (value != null && !value.isEmpty()) {
            attributes.put(name, value);
        }
    }

    /**
     * Publishes or schedules the message according to the delivery mode.
     *
     * @return what happened
     */
    static SendOutcome deliver(
            MessageSender sender, GcpConnection connection, OutboundMessage message, DeliveryMode mode) {
        if (mode == DeliveryMode.IMMEDIATE) {
            return new SendOutcome(mode, message.topic(), sender.sendNow(connection, message));
        }
        sender.sendAfterCommit(connection, message);
        return new SendOutcome(mode, message.topic(), null);
    }
}
