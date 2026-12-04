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
import org.operaton.bpm.engine.runtime.Execution;
import org.operaton.bpm.engine.runtime.ExecutionQuery;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstanceQuery;
import org.operaton.bpm.engine.runtime.SignalEventReceivedBuilder;

/**
 * {@code operaton-bpm:signal}: with the option {@code signalName}, broadcasts a signal event; with the option
 * {@code activityId}, signals the one execution of the process instance (header or property
 * {@code CamelOperatonBpmProcessInstanceId}, or found by {@code CamelOperatonBpmBusinessKey}) that waits in that activity (a
 * receive task, for example). The body becomes the variables as for {@code start}. A missing or ambiguous target
 * fails the exchange.
 */
public class SignalProducer extends DefaultProducer {

    private final OperatonBpmEndpoint endpoint;

    public SignalProducer(OperatonBpmEndpoint endpoint) {
        super(endpoint);
        this.endpoint = endpoint;
    }

    @Override
    public void process(Exchange exchange) {
        RuntimeService runtime = endpoint.getProcessEngine().getRuntimeService();
        Map<String, Object> variables = new HashMap<>(Exchanges.bodyVariables(exchange, endpoint));

        if (endpoint.getSignalName() != null) {
            SignalEventReceivedBuilder signal =
                    runtime.createSignalEvent(endpoint.getSignalName()).setVariables(variables);
            if (endpoint.getTenantId() != null) {
                signal.tenantId(endpoint.getTenantId());
            }
            signal.send();
            return;
        }

        String processInstanceId = Exchanges.lookup(exchange, EXCHANGE_HEADER_PROCESS_INSTANCE_ID);
        String businessKey = Exchanges.lookup(exchange, EXCHANGE_HEADER_BUSINESS_KEY);
        if (processInstanceId == null && businessKey != null) {
            ProcessInstanceQuery query = runtime.createProcessInstanceQuery().processInstanceBusinessKey(businessKey);
            if (endpoint.getProcessDefinitionKey() != null) {
                query.processDefinitionKey(endpoint.getProcessDefinitionKey());
            }
            ProcessInstance instance = query.singleResult();
            if (instance != null) {
                processInstanceId = instance.getId();
            }
        }
        if (processInstanceId == null) {
            throw new IllegalArgumentException("Could not find the process instance to signal: neither "
                    + EXCHANGE_HEADER_PROCESS_INSTANCE_ID
                    + " is set nor does a process instance have the business key '"
                    + businessKey + "' (" + EXCHANGE_HEADER_BUSINESS_KEY + ")");
        }
        ExecutionQuery query = runtime.createExecutionQuery()
                .processInstanceId(processInstanceId)
                .activityId(endpoint.getActivityId());
        if (endpoint.getProcessDefinitionKey() != null) {
            query.processDefinitionKey(endpoint.getProcessDefinitionKey());
        }
        Execution execution = query.singleResult();
        if (execution == null) {
            throw new IllegalStateException("Process instance '" + processInstanceId
                    + "' has no execution waiting in the" + " activity '" + endpoint.getActivityId() + "'");
        }
        runtime.signal(execution.getId(), variables);
        exchange.setProperty(EXCHANGE_HEADER_PROCESS_INSTANCE_ID, processInstanceId);
    }
}
