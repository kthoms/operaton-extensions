/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;

/**
 * Executes the subscription's action for one message. Stateless besides the immutable subscription; thread-safe.
 * Throws {@link MappingException} when the message does not fit the mapping and the engine's exception when the engine
 * call fails.
 */
final class MessageHandler {

    private final InboundSubscription subscription;
    private final RuntimeService runtimeService;

    MessageHandler(InboundSubscription subscription, RuntimeService runtimeService) {
        this.subscription = subscription;
        this.runtimeService = runtimeService;
    }

    void handle(InboundMessage message) {
        String businessKey = null;
        if (subscription.businessKey() != null) {
            Object value = subscription.businessKey().extract(message);
            if (value == null) {
                // a missing key must never turn into a correlation or start without it
                throw new MappingException("message %s: the business key (source '%s') has no value"
                        .formatted(message.coordinates(), subscription.businessKey()));
            }
            businessKey = value.toString();
        }
        Map<String, Object> variables = new HashMap<>();
        subscription.variables().forEach((name, source) -> {
            Object value = source.extract(message);
            if (value != null) {
                variables.put(name, value);
            }
        });
        if (subscription.action() == InboundAction.START_PROCESS) {
            start(businessKey, variables);
        } else {
            correlate(message, businessKey, variables);
        }
    }

    private void start(String businessKey, Map<String, Object> variables) {
        ProcessInstantiationBuilder builder =
                runtimeService.createProcessInstanceByKey(subscription.processDefinitionKey());
        if (subscription.tenantId() != null) {
            builder.processDefinitionTenantId(subscription.tenantId());
        }
        if (businessKey != null) {
            builder.businessKey(businessKey);
        }
        builder.setVariables(variables).execute();
    }

    private void correlate(InboundMessage message, String businessKey, Map<String, Object> variables) {
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(subscription.messageName());
        if (subscription.tenantId() != null) {
            builder.tenantId(subscription.tenantId());
        }
        if (businessKey != null) {
            builder.processInstanceBusinessKey(businessKey);
        }
        subscription.correlationKeys().forEach((name, source) -> {
            Object value = source.extract(message);
            if (value == null) {
                throw new MappingException("message %s: correlation key '%s' (source '%s') has no value"
                        .formatted(message.coordinates(), name, source));
            }
            builder.processInstanceVariableEquals(name, value);
        });
        builder.setVariables(variables).correlate();
    }
}
