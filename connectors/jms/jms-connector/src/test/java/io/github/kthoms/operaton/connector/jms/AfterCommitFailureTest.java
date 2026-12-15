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
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** A broker that cannot be reached: the process stays committed, the failure is reported. */
class AfterCommitFailureTest {

    static final List<String> FAILED_DESTINATIONS = new CopyOnWriteArrayList<>();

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
                        .username("secret-user")
                        .password("s3cr3t")
                        .recoveryInterval(Duration.ofMillis(500))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED_DESTINATIONS.add(message.destination()));
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void processIsCommittedAndTheFailureHandlerIsCalled() {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-connector",
                        Variables.putValue("destination", "lost").putValue("payload", "x"));

        // the send runs on a sender thread after the command returned
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(FAILED_DESTINATIONS).containsExactly("lost"));
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void sendNowReportsTheFailureWithoutCredentials() {
        assertThatThrownBy(() -> PLUGIN.getBrokers()
                        .get("main")
                        .publisher()
                        .sendNow(OutboundMessage.builder("q").build()))
                .isInstanceOf(JmsDeliveryException.class)
                .hasMessageContaining("Cannot connect to JMS broker 'main'")
                .hasMessageNotContaining("s3cr3t");
        assertThat(PLUGIN.getBrokers().get("main").config().toString()).doesNotContain("s3cr3t");
    }
}
