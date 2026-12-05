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
package io.github.kthoms.operaton.connector.mqtt.connector;

import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/** The {@code mqtt-publish} connector: publishes a message to a topic; parameters in {@link PublishAction}. */
public class MqttPublishConnector extends AbstractMqttConnector {

    /** The connector id used in BPMN: {@code <operaton:connectorId>mqtt-publish</operaton:connectorId>}. */
    public static final String ID = "mqtt-publish";

    public MqttPublishConnector() {
        super(ID, PublishAction.PARAMETERS);
    }

    @Override
    Map<String, Object> invoke(MqttBrokers brokers, Map<String, Object> parameters, DelegateExecution execution) {
        PublishAction.Outcome outcome = PublishAction.execute(brokers, parameters, execution);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("deliveryMode", outcome.mode().name());
        result.put("broker", outcome.broker());
        result.put("topic", outcome.topic());
        result.put("qos", outcome.qos().level());
        result.put("confirmed", outcome.confirmed());
        return result;
    }
}
