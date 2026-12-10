/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus.inbound;

import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;

/**
 * Executes the subscription's action for one message. Stateless besides the immutable subscription; thread-safe.
 * Throws {@link MappingException} when the message does not fit the mapping and the engine's exception when the engine
 * call fails.
 */
class MessageHandler {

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
            if (businessKey.length() > InboundSubscription.MAX_BUSINESS_KEY_LENGTH) {
                // the engine's column holds 255 characters: the engine call would fail on every delivery
                throw new MappingException(
                        "message %s: the business key (source '%s') has %d characters, the limit is %d (the engine's"
                                        .formatted(
                                                message.coordinates(),
                                                subscription.businessKey(),
                                                businessKey.length(),
                                                InboundSubscription.MAX_BUSINESS_KEY_LENGTH)
                                + " business key column)");
            }
        }
        Map<String, Object> variables = new HashMap<>();
        subscription.variables().forEach((name, source) -> {
            Object value = limited(message, name, source.extract(message));
            if (value != null) {
                variables.put(name, value);
            }
        });
        switch (subscription.action()) {
            case START_PROCESS -> start(businessKey, variables);
            case CORRELATE_MESSAGE -> correlate(message, businessKey, variables);
            case START_BY_MESSAGE -> startByMessage(businessKey, variables);
        }
    }

    /**
     * Fails loudly, when the consumer starts, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every correlated message would fail in the engine and end in the dead-letter queue with a
     * reason that hides the cause. Builds a correlation builder without executing it.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    void verifyEngine() {
        if (subscription.action() == InboundAction.CORRELATE_MESSAGE) {
            executionsOnly(runtimeService.createMessageCorrelation(subscription.messageName()));
        }
    }

    /**
     * A string longer than the limit would fail when the engine flushes it into its text column, and the redelivery
     * would repeat the failure: such a message is poison.
     */
    private Object limited(InboundMessage message, String variable, Object value) {
        if (value instanceof String text && text.length() > subscription.maxVariableLength()) {
            throw new MappingException(
                    "message %s: the value of variable '%s' has %d characters, the limit is %d (max-variable-length)"
                            .formatted(
                                    message.coordinates(), variable, text.length(), subscription.maxVariableLength()));
        }
        return value;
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

    private void startByMessage(String businessKey, Map<String, Object> variables) {
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(subscription.messageName());
        if (subscription.tenantId() != null) {
            builder.tenantId(subscription.tenantId());
        }
        if (businessKey != null) {
            builder.processInstanceBusinessKey(businessKey);
        }
        builder.setVariables(variables).correlateStartMessage();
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
            if (value instanceof String text && text.length() > subscription.maxVariableLength()) {
                // a variable that holds a longer string cannot exist (mapped variables are bounded the same way), so
                // the correlation could never match and would fail on every delivery
                throw new MappingException(
                        "message %s: correlation key '%s' has %d characters, the limit is %d (max-variable-length)"
                                .formatted(
                                        message.coordinates(), name, text.length(), subscription.maxVariableLength()));
            }
            builder.processInstanceVariableEquals(name, value);
        });
        // A correlating subscription must only ever reach a waiting instance. Without this the engine falls back to a
        // message START event of the same name when no execution matches, and a subscription that promises "correlate"
        // would start a process.
        executionsOnly(builder);
        builder.setVariables(variables).correlate();
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has had it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException(
                    "the engine's message correlation builder is a %s: only %s can be restricted to waiting executions, which correlating subscriptions need"
                            .formatted(builder.getClass().getName(), MessageCorrelationBuilderImpl.class.getName()));
        }
        impl.executionsOnly();
    }
}
