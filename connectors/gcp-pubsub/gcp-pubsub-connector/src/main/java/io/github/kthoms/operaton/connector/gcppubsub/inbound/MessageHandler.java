/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub.inbound;

import io.github.kthoms.operaton.connector.gcppubsub.GcpPubSubException;
import io.github.kthoms.operaton.connector.gcppubsub.internal.LongText;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;

/**
 * Executes the subscription's action for one message. Stateless besides the immutable subscription; thread-safe.
 * A mapped text longer than the {@code string-variable-limit} becomes a JSON object value instead of a string variable
 * (a string variable is stored in at most 2000 characters on Oracle and 4000 on the other databases, so a longer one
 * would fail the engine call and loop the message); the message is never refused for its length, except that an engine without a JSON serializer cannot store such a text: the message is then poison (a {@link MappingException} with the reason), because retrying cannot help.
 * Throws {@link MappingException} when the message does not fit the mapping and the engine's exception when the engine
 * call fails.
 */
final class MessageHandler {

    private final InboundSubscription subscription;
    private final RuntimeService runtimeService;
    private final int stringVariableLimit;
    private final ProcessEngineConfigurationImpl configuration;

    /** A handler with the default limit and no engine configuration: a text over the limit is poison. */
    MessageHandler(InboundSubscription subscription, RuntimeService runtimeService) {
        this(subscription, runtimeService, LongText.DEFAULT_STRING_VARIABLE_LIMIT, null);
    }

    MessageHandler(
            InboundSubscription subscription,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        this.subscription = subscription;
        this.runtimeService = runtimeService;
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.configuration = configuration;
    }

    /**
     * Fails loudly, when the consumer starts, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every correlated message would fail in the engine and be nacked, with a reason that hides
     * the cause. Builds a correlation builder without executing it.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    void verifyEngine() {
        if (subscription.action() == InboundAction.CORRELATE_MESSAGE) {
            executionsOnly(runtimeService.createMessageCorrelation(subscription.messageName()));
        }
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
                variables.put(name, storable(message, name, value));
            }
        });
        if (subscription.action() == InboundAction.START_PROCESS) {
            start(businessKey, variables);
        } else {
            correlate(message, businessKey, variables);
        }
    }

    /** The value to hand to the engine: a text over the limit as a JSON object value (the one chokepoint). */
    private Object storable(InboundMessage message, String name, Object value) {
        try {
            return LongText.value(value, stringVariableLimit, configuration);
        } catch (GcpPubSubException e) {
            throw new MappingException(
                    "message %s: variable '%s' cannot be stored: %s"
                            .formatted(message.coordinates(), name, e.getMessage()),
                    e);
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
        // A correlating subscription must only ever reach a waiting instance. Without this the engine falls back to a
        // message START event of the same name when no execution matches, and a subscription that promises "correlate"
        // would start a process.
        executionsOnly(builder);
        builder.setVariables(variables).correlate();
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the
     * implementation class has it on every supported minor (2.0, 2.1, 2.2, covered by the tests of each).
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
