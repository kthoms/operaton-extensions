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

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The engine stops firing the listeners of a transaction at the first one that throws. All messages of one command
 * therefore go through one listener: every message is queued or reported as rejected, and only then the first
 * rejection is thrown ({@code THROW}), the others suppressed.
 */
class OneListenerPerTransactionTest {

    static final StuckBroker STUCK = new StuckBroker();
    static final List<String> REJECTED = new CopyOnWriteArrayList<>();
    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final MqttConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static MqttConnectorPlugin plugin() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", "localhost")
                        .port(STUCK.port())
                        .connectTimeout(Duration.ofSeconds(60))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setAfterCommitThreads(1);
        plugin.setAfterCommitQueueCapacity(1);
        plugin.setAfterCommitShutdownTimeoutMillis(300);
        DeliveryFailureHandler throwing = DeliveryFailureHandler.throwing();
        plugin.setDeliveryFailureHandler(new DeliveryFailureHandler() {
            @Override
            public void onFailure(OutboundMessage message, MqttDeliveryException failure) {
                FAILED.add(message.topic());
                throwing.onFailure(message, failure);
            }

            @Override
            public void onRejected(OutboundMessage message, MqttDeliveryException failure) {
                REJECTED.add(message.topic());
                throwing.onRejected(message, failure);
            }
        });
        return plugin;
    }

    @AfterAll
    static void close() {
        PLUGIN.close();
        STUCK.close();
    }

    @Test
    @Deployment(resources = "bpmn/send-many.bpmn")
    void everyMessageOfOneTransactionIsQueuedOrReportedAndTheFirstRejectionIsThrown() {
        SendManyDelegate.plugin = PLUGIN;
        // occupy the only sender thread: it connects to the stuck broker and stays there
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-many", Variables.putValue("prefix", "warm").putValue("count", 1));
        await().atMost(Duration.ofSeconds(10)).until(() -> STUCK.connections() > 0);

        // one place in the queue: of three messages in one transaction the first fits, the other two are rejected
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() -> engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "send-many", Variables.putValue("prefix", "many").putValue("count", 3)));

        // rejected on the committing thread only: onFailure is for sends that failed on a sender thread
        assertThat(FAILED).noneMatch(f -> f.startsWith("many"));
        assertThat(REJECTED).containsExactly("many/2", "many/3");
        assertThat(thrown).hasStackTraceContaining("many/2").hasStackTraceContaining("was not queued");
        Throwable cause = thrown;
        while (cause.getSuppressed().length == 0 && cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertThat(cause.getSuppressed()).hasSize(1);
        assertThat(cause.getSuppressed()[0]).hasMessageContaining("many/3");
        // the transaction committed and the one message that fitted is queued exactly once
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processDefinitionKey("send-many")
                        .finished()
                        .count())
                .isEqualTo(2);
        assertThat(PLUGIN.getBrokers().dispatcher().queued()).isEqualTo(1);
    }
}
