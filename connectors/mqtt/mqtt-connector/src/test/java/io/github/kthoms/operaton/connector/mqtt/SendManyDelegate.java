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

/** Publishes {@code count} messages to {@code <prefix>/<n>} after commit, all in the one engine transaction. */
public class SendManyDelegate implements JavaDelegate {

    public static volatile MqttConnectorPlugin plugin;

    @Override
    public void execute(DelegateExecution execution) {
        String prefix = (String) execution.getVariable("prefix");
        int count = ((Number) execution.getVariable("count")).intValue();
        for (int i = 1; i <= count; i++) {
            plugin.getBrokers()
                    .get("main")
                    .publisher()
                    .publishAfterCommit(
                            OutboundMessage.builder(prefix + "/" + i).text("x").build());
        }
    }
}
