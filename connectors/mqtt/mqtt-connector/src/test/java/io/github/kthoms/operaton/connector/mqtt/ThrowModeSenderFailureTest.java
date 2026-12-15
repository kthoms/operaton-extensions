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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureMode;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.slf4j.LoggerFactory;

/**
 * {@code THROW} throws only for a message that cannot be queued. A send that fails on a sender thread (here: an
 * unreachable broker) has nobody to throw to: the command that started the process returns normally and the failure
 * is logged at ERROR.
 */
class ThrowModeSenderFailureTest {

    static final MqttConnectorPlugin PLUGIN = unreachable();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static MqttConnectorPlugin unreachable() {
        MqttConnectorPlugin plugin = new MqttConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", "localhost")
                        .port(1)
                        .connectTimeout(Duration.ofSeconds(2))
                        .build()));
        plugin.setAutoStartConsumers(false);
        plugin.setDeliveryFailureMode(DeliveryFailureMode.THROW);
        return plugin;
    }

    @Test
    @Deployment(resources = "bpmn/send-connector.bpmn")
    void aSendThatFailsOnTheSenderThreadIsOnlyLoggedAlthoughTheModeIsThrow() {
        Logger logger = (Logger) LoggerFactory.getLogger(DeliveryFailureHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "send-connector",
                            Variables.putValue("topic", "lost").putValue("payload", "x"));

            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(appender.list)
                            .anySatisfy(e -> assertThat(e.getLevel()).isEqualTo(Level.ERROR))
                            .anySatisfy(e -> assertThat(e.getFormattedMessage()).contains("NOT delivered")));
            assertThat(engine.getHistoryService()
                            .createHistoricProcessInstanceQuery()
                            .finished()
                            .count())
                    .isEqualTo(1);
        } finally {
            logger.detachAppender(appender);
        }
    }
}
