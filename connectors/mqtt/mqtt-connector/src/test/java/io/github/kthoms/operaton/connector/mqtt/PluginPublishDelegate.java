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
package io.github.kthoms.operaton.connector.mqtt;

import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Publishes to the topic in the variable {@code topic} through the plugin's brokers, the way application code does (it
 * asks the plugin, not a captured reference): a handler thread that needs {@link MqttConnectorPlugin#getBrokers()}
 * while the plugin is closing.
 */
public class PluginPublishDelegate implements JavaDelegate {

    public static volatile MqttConnectorPlugin plugin;

    @Override
    public void execute(DelegateExecution execution) {
        plugin.getBrokers()
                .get("main")
                .publisher()
                .publishNow(OutboundMessage.builder((String) execution.getVariable("topic"))
                        .text("hello")
                        .build());
    }
}
