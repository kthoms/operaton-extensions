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
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstanceWithVariables;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;

/**
 * {@code operaton-bpm:start?processDefinitionKey=...}: starts a process instance. Variables come from the body (see
 * {@code copyBodyAsVariable}), optionally from the headers ({@code copyHeaders}) and the exchange properties
 * ({@code copyProperties}). The business key is the header or property {@code CamelOperatonBpmBusinessKey}, the key of
 * the process the option {@code processDefinitionKey} or, without it, the header or property
 * {@code CamelOperatonBpmProcessDefinitionKey}. The ids of the new instance are set as exchange properties; the body
 * becomes the process instance id, or the variables {@code copyVariablesToOutBody} asks for ({@code *}, a list, or one name).
 */
public class StartProcessProducer extends DefaultProducer {

    private final OperatonBpmEndpoint endpoint;

    public StartProcessProducer(OperatonBpmEndpoint endpoint) {
        super(endpoint);
        this.endpoint = endpoint;
    }

    @Override
    public void process(Exchange exchange) {
        String key = endpoint.getProcessDefinitionKey();
        if (key == null) {
            key = Exchanges.lookup(exchange, EXCHANGE_HEADER_PROCESS_DEFINITION_KEY);
        }
        if (key == null) {
            throw new IllegalArgumentException("No process to start: set the option processDefinitionKey or the header "
                    + EXCHANGE_HEADER_PROCESS_DEFINITION_KEY + " (" + endpoint.getEndpointUri() + ")");
        }

        Map<String, Object> variables = new HashMap<>();
        if (endpoint.isCopyProperties()) {
            variables.putAll(endpoint.storableVariables(exchange.getProperties()));
        }
        if (endpoint.isCopyHeaders()) {
            variables.putAll(endpoint.storableVariables(exchange.getMessage().getHeaders()));
        }
        variables.putAll(Exchanges.bodyVariables(exchange, endpoint));

        RuntimeService runtime = endpoint.getProcessEngine().getRuntimeService();
        ProcessInstantiationBuilder builder = runtime.createProcessInstanceByKey(key);
        String businessKey = Exchanges.lookup(exchange, EXCHANGE_HEADER_BUSINESS_KEY);
        if (businessKey != null) {
            builder.businessKey(businessKey);
        }
        if (endpoint.getTenantId() != null) {
            builder.processDefinitionTenantId(endpoint.getTenantId());
        }
        ProcessInstanceWithVariables instance = builder.setVariables(variables).executeWithVariablesInReturn();

        if (instance.getBusinessKey() != null) {
            exchange.setProperty(EXCHANGE_HEADER_BUSINESS_KEY, instance.getBusinessKey());
        }
        exchange.setProperty(EXCHANGE_HEADER_PROCESS_DEFINITION_ID, instance.getProcessDefinitionId());
        exchange.setProperty(EXCHANGE_HEADER_PROCESS_INSTANCE_ID, instance.getProcessInstanceId());
        exchange.getMessage().setBody(outBody(instance));
    }

    private Object outBody(ProcessInstanceWithVariables instance) {
        String spec = endpoint.getCopyVariablesToOutBody();
        if (spec == null || spec.isBlank()) {
            return instance.getProcessInstanceId();
        }
        spec = spec.trim();
        if (spec.equals("*")) {
            return new HashMap<>(instance.getVariables());
        }
        if (spec.contains(",")) {
            Map<String, Object> selected = new HashMap<>();
            for (String name : spec.split(",")) {
                Object value = instance.getVariables().get(name.trim());
                if (value != null) {
                    selected.put(name.trim(), value);
                }
            }
            return selected;
        }
        return instance.getVariables().get(spec);
    }
}
