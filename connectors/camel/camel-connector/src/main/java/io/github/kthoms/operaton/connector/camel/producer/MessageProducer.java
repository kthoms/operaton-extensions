/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-camel (Apache-2.0)
 * and adapted to Operaton and Camel 4 by the Operaton Extensions contributors.
 */
package io.github.kthoms.operaton.connector.camel.producer;

import static io.github.kthoms.operaton.connector.camel.OperatonBpmConstants.*;

import io.github.kthoms.operaton.connector.camel.OperatonBpmEndpoint;
import java.util.HashMap;
import java.util.Map;
import org.apache.camel.Exchange;
import org.apache.camel.support.DefaultProducer;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.MessageCorrelationResult;

/**
 * {@code operaton-bpm:message?messageName=...}: correlates a message to a waiting process instance (a receive task
 * or an intermediate or boundary message event), or starts one through a message start event. The target is chosen
 * by {@code CamelOperatonBpmProcessInstanceId}, {@code CamelOperatonBpmBusinessKey} (header or exchange property) and, with the
 * option {@code correlationKeyName}, by the process variable of that name equal to {@code CamelOperatonBpmCorrelationKey}
 * (a String, or the type named by {@code CamelOperatonBpmCorrelationKeyType}: String, Integer, Long, Short, Double, Boolean, BigDecimal or UUID). The body becomes message variables as for
 * {@code start}. Exactly one match is required: no match and several matches fail the exchange.
 */
public class MessageProducer extends DefaultProducer {

    private static final Map<String, Class<?>> CORRELATION_KEY_TYPES = Map.of(
            String.class.getName(), String.class,
            Integer.class.getName(), Integer.class,
            Long.class.getName(), Long.class,
            Short.class.getName(), Short.class,
            Double.class.getName(), Double.class,
            Boolean.class.getName(), Boolean.class,
            java.math.BigDecimal.class.getName(), java.math.BigDecimal.class,
            java.util.UUID.class.getName(), java.util.UUID.class);

    private final OperatonBpmEndpoint endpoint;

    public MessageProducer(OperatonBpmEndpoint endpoint) {
        super(endpoint);
        this.endpoint = endpoint;
    }

    @Override
    public void process(Exchange exchange) throws Exception {
        MessageCorrelationBuilder builder =
                endpoint.getProcessEngine().getRuntimeService().createMessageCorrelation(endpoint.getMessageName());

        String processInstanceId = Exchanges.lookup(exchange, EXCHANGE_HEADER_PROCESS_INSTANCE_ID);
        if (processInstanceId != null) {
            builder.processInstanceId(processInstanceId);
        }
        String businessKey = Exchanges.lookup(exchange, EXCHANGE_HEADER_BUSINESS_KEY);
        if (businessKey != null) {
            builder.processInstanceBusinessKey(businessKey);
        }
        if (endpoint.getCorrelationKeyName() != null) {
            builder.processInstanceVariableEquals(endpoint.getCorrelationKeyName(), correlationKey(exchange));
        }
        if (endpoint.getTenantId() != null) {
            builder.tenantId(endpoint.getTenantId());
        }
        Map<String, Object> variables = new HashMap<>(Exchanges.bodyVariables(exchange, endpoint));
        builder.setVariables(variables);

        MessageCorrelationResult result = builder.correlateWithResult();
        if (result.getProcessInstance() != null) {
            exchange.setProperty(
                    EXCHANGE_HEADER_PROCESS_INSTANCE_ID,
                    result.getProcessInstance().getId());
            exchange.setProperty(
                    EXCHANGE_HEADER_PROCESS_DEFINITION_ID,
                    result.getProcessInstance().getProcessDefinitionId());
        } else if (result.getExecution() != null) {
            exchange.setProperty(
                    EXCHANGE_HEADER_PROCESS_INSTANCE_ID, result.getExecution().getProcessInstanceId());
        }
    }

    private Object correlationKey(Exchange exchange) throws Exception {
        Object key = exchange.getProperty(EXCHANGE_HEADER_CORRELATION_KEY);
        if (key == null) {
            key = exchange.getMessage().getHeader(EXCHANGE_HEADER_CORRELATION_KEY);
        }
        if (key == null) {
            throw new IllegalArgumentException("Missing value " + EXCHANGE_HEADER_CORRELATION_KEY
                    + " (header or exchange property) for the correlation key '" + endpoint.getCorrelationKeyName()
                    + "' of the message '" + endpoint.getMessageName() + "'");
        }
        String type = Exchanges.lookup(exchange, EXCHANGE_HEADER_CORRELATION_KEY_TYPE);
        if (type != null) {
            // the type name comes from a header: only simple value types are accepted, no class is loaded by name
            Class<?> clazz = CORRELATION_KEY_TYPES.get(type);
            if (clazz == null) {
                throw new IllegalArgumentException(EXCHANGE_HEADER_CORRELATION_KEY_TYPE + " '" + type
                        + "' is not supported, use one of " + CORRELATION_KEY_TYPES.keySet());
            }
            return exchange.getContext().getTypeConverter().mandatoryConvertTo(clazz, exchange, key);
        }
        return key;
    }
}
