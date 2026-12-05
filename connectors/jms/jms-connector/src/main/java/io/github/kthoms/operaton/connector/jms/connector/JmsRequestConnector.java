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
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * The {@code jms-request} connector: sends a request with a temporary reply queue and returns the reply; parameters
 * in {@link RequestAction}. It blocks until the reply arrives or {@code timeoutMs} passes, inside the engine
 * transaction.
 */
public class JmsRequestConnector extends AbstractJmsConnector {

    /** The connector id used in BPMN: {@code <operaton:connectorId>jms-request</operaton:connectorId>}. */
    public static final String ID = "jms-request";

    public JmsRequestConnector() {
        super(ID, RequestAction.PARAMETERS);
    }

    @Override
    Map<String, Object> invoke(JmsBrokers brokers, Map<String, Object> parameters, DelegateExecution execution) {
        RequestAction.Outcome outcome = RequestAction.execute(brokers, parameters, execution);
        ReplyMessage reply = outcome.reply();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("broker", outcome.broker());
        result.put("destination", outcome.destination());
        result.put("destinationType", outcome.destinationType().name());
        result.put("replyBody", reply.body());
        result.put("replyProperties", reply.properties());
        result.put("replyMessageId", reply.messageId());
        result.put("replyCorrelationId", reply.correlationId());
        result.put("replyType", reply.jmsType());
        return result;
    }
}
