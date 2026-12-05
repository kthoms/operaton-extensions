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
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureMode;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import java.time.Duration;
import java.util.Map;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** {@code DeliveryFailureMode.THROW} driven through a real engine commit with an unreachable broker. */
class ThrowModeTest {

    static final JmsConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static JmsConnectorPlugin unreachable() {
        JmsConnectorPlugin plugin = new JmsConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", new ActiveMQConnectionFactory("tcp://localhost:1"))
                        .recoveryInterval(Duration.ofMillis(500))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void instanceIsCommittedAndTheDeliveryFailureReachesTheCaller() {
        assertThatThrownBy(() -> engine.getRuntimeService()
                        .startProcessInstanceByKey(
                                "send-connector",
                                Variables.putValue("destination", "thrown").putValue("payload", "x")))
                .hasStackTraceContaining(JmsDeliveryException.class.getName())
                .hasStackTraceContaining("Cannot connect to JMS broker 'main'");

        // the process state is committed although the caller got the exception
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("send-connector")
                        .finished()
                        .count())
                .isEqualTo(1);
    }
}
