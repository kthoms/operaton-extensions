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

import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;

/**
 * Executes the subscription's action for one message. Stateless besides the immutable subscription; thread-safe.
 * Throws {@link MappingException} when the message does not fit the mapping and the engine's exception when the
 * engine call fails.
 */
final class MessageHandler {

    private final MqttSubscription subscription;
    private final RuntimeService runtimeService;

    MessageHandler(MqttSubscription subscription, RuntimeService runtimeService) {
        this.subscription = subscription;
        this.runtimeService = runtimeService;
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
                throw new MappingException("message from %s: correlation key '%s' (source '%s') has no value"
                        .formatted(message.describe(), name, source));
            }
            builder.processInstanceVariableEquals(name, value);
        });
        builder.setVariables(variables).correlate();
    }
}
