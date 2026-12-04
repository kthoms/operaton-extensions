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
package io.github.kthoms.operaton.connector.jms.connector;

import io.github.kthoms.operaton.connector.jms.broker.JmsBrokers;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that sends a message; the alternative to the {@code jms-send} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="send" operaton:delegateExpression="${jmsSend}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="destination">order.status</operaton:inputParameter>
 *     <operaton:inputParameter name="destinationType">TOPIC</operaton:inputParameter>
 *     <operaton:inputParameter name="body">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * For {@code deliveryMode = IMMEDIATE} the activity gets the local variable {@code jmsConfirmed}. See
 * {@link SendAction} for the parameters. Thread-safe: immutable apart from the thread-safe brokers.
 */
public class JmsSendDelegate implements JavaDelegate {

    private final JmsBrokers brokers;

    public JmsSendDelegate(JmsBrokers brokers) {
        this.brokers = Objects.requireNonNull(brokers, "brokers");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : SendAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        SendAction.Outcome outcome = SendAction.execute(brokers, parameters, execution);
        if (outcome.confirmed()) {
            execution.setVariableLocal("jmsConfirmed", true);
        }
    }
}
