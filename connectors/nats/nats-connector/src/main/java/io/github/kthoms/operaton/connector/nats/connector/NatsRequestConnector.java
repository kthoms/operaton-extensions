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
package io.github.kthoms.operaton.connector.nats.connector;

import io.github.kthoms.operaton.connector.nats.publisher.ReplyMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * The {@code nats-request} connector: sends a request with a reply inbox and returns the reply; parameters in
 * {@link RequestAction}. It blocks until the reply arrives or {@code timeoutMs} passes, inside the engine
 * transaction.
 */
public class NatsRequestConnector extends AbstractNatsConnector {

    /** The connector id used in BPMN: {@code <operaton:connectorId>nats-request</operaton:connectorId>}. */
    public static final String ID = "nats-request";

    public NatsRequestConnector() {
        super(ID, RequestAction.PARAMETERS);
    }

    @Override
    Map<String, Object> invoke(NatsServers servers, Map<String, Object> parameters, DelegateExecution execution) {
        RequestAction.Outcome outcome = RequestAction.execute(servers, parameters, execution);
        ReplyMessage reply = outcome.reply();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("server", outcome.server());
        result.put("subject", outcome.subject());
        result.put("replyBody", reply.body());
        result.put("replyHeaders", reply.headers());
        result.put("replySubject", reply.subject());
        return result;
    }
}
