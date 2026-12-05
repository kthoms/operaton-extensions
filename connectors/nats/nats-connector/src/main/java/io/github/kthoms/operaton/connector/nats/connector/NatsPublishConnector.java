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

import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * The {@code nats-publish} connector: publishes a message to a subject, with core NATS or JetStream; parameters in
 * {@link PublishAction}.
 */
public class NatsPublishConnector extends AbstractNatsConnector {

    /** The connector id used in BPMN: {@code <operaton:connectorId>nats-publish</operaton:connectorId>}. */
    public static final String ID = "nats-publish";

    public NatsPublishConnector() {
        super(ID, PublishAction.PARAMETERS);
    }

    @Override
    Map<String, Object> invoke(NatsServers servers, Map<String, Object> parameters, DelegateExecution execution) {
        PublishAction.Outcome outcome = PublishAction.execute(servers, parameters, execution);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deliveryMode", outcome.mode().name());
        result.put("server", outcome.server());
        result.put("subject", outcome.subject());
        result.put("jetStream", outcome.jetStream());
        result.put("confirmed", outcome.confirmed());
        if (outcome.confirmed() && outcome.result().jetStream()) {
            result.put("stream", outcome.result().stream());
            result.put("sequence", outcome.result().sequence());
            result.put("duplicate", outcome.result().duplicate());
        }
        return result;
    }
}
