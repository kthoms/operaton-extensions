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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mqtt.broker.MqttBroker;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttSession;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** close() racing a publish that is still connecting: no connection survives the close, no publish succeeds after it. */
class SessionCloseRaceTest {

    @Test
    void noConnectionOutlivesAClosedSession() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (MqttBrokers brokers = new MqttBrokers(
                Map.of("main", MosquittoBroker.config("main")), null, DeliveryFailureHandler.logging())) {
            MqttBroker broker = brokers.get(null);
            for (int i = 0; i < 40; i++) {
                MqttSession session = broker.openSession(MosquittoBroker.unique("race"), null);
                CountDownLatch go = new CountDownLatch(1);
                var publish = pool.submit(() -> {
                    go.await();
                    try {
                        session.publish(OutboundMessage.builder("race/x").build());
                    } catch (MqttDeliveryException closedFirst) {
                        // the close won the race: fine
                    }
                    return null;
                });
                var close = pool.submit(() -> {
                    go.await();
                    session.close();
                    return null;
                });
                go.countDown();
                publish.get();
                close.get();

                assertThat(session.isConnected()).as("iteration %d", i).isFalse();
                assertThatThrownBy(() -> session.publish(
                                OutboundMessage.builder("race/x").build()))
                        .isInstanceOf(MqttDeliveryException.class)
                        .hasMessageContaining("closed");
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
