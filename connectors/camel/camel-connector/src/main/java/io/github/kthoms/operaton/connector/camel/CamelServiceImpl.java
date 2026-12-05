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
package io.github.kthoms.operaton.connector.camel;

import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.BpmnExecutionContext;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * {@link CamelService} on a {@link CamelSender}. Uses the engine's internal {@code Context} to find the current
 * execution, as camunda-bpm-camel does, so that the expression needs no execution argument.
 */
public class CamelServiceImpl implements CamelService {

    private final CamelSender sender;

    public CamelServiceImpl(CamelSender sender) {
        this.sender = Objects.requireNonNull(sender, "sender");
    }

    @Override
    public Object sendTo(String endpointUri) throws Exception {
        return sendTo(endpointUri, null, null);
    }

    @Override
    public Object sendTo(String endpointUri, String processVariables) throws Exception {
        return sendTo(endpointUri, processVariables, null);
    }

    @Override
    public Object sendTo(String endpointUri, String processVariables, String correlationKey) throws Exception {
        BpmnExecutionContext context = Context.getBpmnExecutionContext();
        if (context == null) {
            throw new IllegalStateException("camel.sendTo can only be called from a process execution (a service task"
                    + " expression, a listener), there is no current BPMN execution");
        }
        DelegateExecution execution = context.getExecution();
        return sender.send(
                execution,
                new CamelSender.Request(
                        endpointUri,
                        processVariables == null ? null : CamelSender.parseVariableNames(processVariables),
                        null,
                        correlationKey,
                        true));
    }
}
