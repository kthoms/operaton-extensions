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
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that publishes a message; the alternative to the {@code mqtt-publish} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="publish" operaton:delegateExpression="${mqttPublish}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="topic">orders/status</operaton:inputParameter>
 *     <operaton:inputParameter name="qos">1</operaton:inputParameter>
 *     <operaton:inputParameter name="body">${event}</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * For {@code deliveryMode = IMMEDIATE} with QoS 1 or 2 the activity gets the local variable {@code mqttConfirmed}. See
 * {@link PublishAction} for the parameters. Thread-safe: immutable apart from the thread-safe brokers.
 */
public class MqttPublishDelegate implements JavaDelegate {

    private final MqttBrokers brokers;

    public MqttPublishDelegate(MqttBrokers brokers) {
        this.brokers = Objects.requireNonNull(brokers, "brokers");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PublishAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        PublishAction.Outcome outcome = PublishAction.execute(brokers, parameters, execution);
        if (outcome.confirmed()) {
            execution.setVariableLocal("mqttConfirmed", true);
        }
    }
}
