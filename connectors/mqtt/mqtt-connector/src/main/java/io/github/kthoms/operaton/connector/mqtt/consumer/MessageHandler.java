/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.mqtt.consumer;

import io.github.kthoms.operaton.connector.mqtt.internal.LongText;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;

/**
 * Executes the subscription's action for one message. Stateless besides the immutable subscription; thread-safe.
 * Throws {@link MappingException} when the message does not fit the mapping and the engine's exception when the
 * engine call fails.
 *
 * <p>Every text a message maps to a variable passes through {@link LongText}: a text longer than the
 * {@code string-variable-limit} is handed to the engine as a JSON object value that reads back as the same
 * {@code String}, so a long payload never fails the engine call at flush time (the message is never refused for its
 * length). When the engine has no JSON serializer the message is poison, with the reason.
 */
final class MessageHandler {

    private final MqttSubscription subscription;
    private final RuntimeService runtimeService;
    private final int stringVariableLimit;
    private final ProcessEngineConfigurationImpl configuration;

    /**
     * @param stringVariableLimit the longest text stored as a string variable, see {@link LongText#checkLimit}
     * @param configuration the engine's configuration, to check for a JSON serializer; may be {@code null}, then a
     *     text over the limit is poison
     */
    MessageHandler(
            MqttSubscription subscription,
            RuntimeService runtimeService,
            int stringVariableLimit,
            ProcessEngineConfigurationImpl configuration) {
        this.subscription = subscription;
        this.runtimeService = runtimeService;
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.configuration = configuration;
    }

    void handle(InboundMessage message) {
        String businessKey = null;
        if (subscription.businessKey() != null) {
            Object value = subscription.businessKey().extract(message);
            businessKey = value == null ? null : value.toString();
            if (businessKey == null && subscription.action() == InboundAction.CORRELATE_MESSAGE) {
                // a correlation without the configured key would match any waiting instance of the message name,
                // so a device that omits the field could drive another device's instance
                throw new MappingException(
                        "message from %s: the business key (source '%s') has no value, a correlation without it would match any waiting instance"
                                .formatted(message.describe(), subscription.businessKey()));
            }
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
        } catch (IllegalStateException e) {
            throw new MappingException(
                    "message from %s: variable '%s' cannot be stored: %s"
                            .formatted(message.describe(), name, e.getMessage()),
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
                throw new MappingException("message from %s: correlation key '%s' (source '%s') has no value"
                        .formatted(message.describe(), name, source));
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
     * Fails loudly, when the consumer starts, if the engine's correlation builder cannot be restricted to waiting
     * executions: otherwise every correlated message would fail in the engine with a reason that hides the cause.
     * Builds a correlation builder without executing it.
     *
     * @throws IllegalStateException when the engine's builder is not the expected class
     */
    void verifyEngine() {
        if (subscription.action() == InboundAction.CORRELATE_MESSAGE) {
            executionsOnly(runtimeService.createMessageCorrelation(subscription.messageName()));
        }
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
