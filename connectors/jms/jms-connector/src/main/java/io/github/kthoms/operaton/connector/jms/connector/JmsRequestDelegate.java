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
import io.github.kthoms.operaton.connector.jms.publisher.ReplyMessage;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate for request/reply; the alternative to the {@code jms-request} connector with the same
 * parameters as input parameters of the service task. The reply is written to the local variables of the activity:
 * {@code jmsReplyBody}, {@code jmsReplyProperties}, {@code jmsReplyMessageId}, {@code jmsReplyCorrelationId} and
 * {@code jmsReplyType}; map them to process variables with output parameters. See {@link RequestAction} for the
 * parameters. Thread-safe: immutable apart from the thread-safe brokers.
 */
public class JmsRequestDelegate implements JavaDelegate {

    private final JmsBrokers brokers;

    public JmsRequestDelegate(JmsBrokers brokers) {
        this.brokers = Objects.requireNonNull(brokers, "brokers");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : RequestAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        ReplyMessage reply =
                RequestAction.execute(brokers, parameters, execution).reply();
        execution.setVariableLocal("jmsReplyBody", reply.body());
        execution.setVariableLocal("jmsReplyProperties", reply.properties());
        execution.setVariableLocal("jmsReplyMessageId", reply.messageId());
        execution.setVariableLocal("jmsReplyCorrelationId", reply.correlationId());
        execution.setVariableLocal("jmsReplyType", reply.jmsType());
    }
}
