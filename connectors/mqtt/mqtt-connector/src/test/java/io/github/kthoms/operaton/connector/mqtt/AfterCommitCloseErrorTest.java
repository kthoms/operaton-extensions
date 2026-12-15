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

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** A fatal error from a failure handler during {@code close()} does not leave the brokers open. */
class AfterCommitCloseErrorTest {

    @Test
    void theBrokersAreClosedAndEveryAbandonedMessageReportedEvenWhenAHandlerThrowsAFatalError() throws Exception {
        List<String> reported = new CopyOnWriteArrayList<>();
        MqttBrokers brokers = new MqttBrokers(
                Map.of("main", BrokerConfig.builder("main", "localhost").port(1).build()),
                null,
                DeliveryFailureHandler.logging(),
                new AfterCommitDispatcher(1, 10, Duration.ofMillis(200)));
        CountDownLatch running = new CountDownLatch(1);
        CountDownLatch never = new CountDownLatch(1);
        brokers.dispatcher()
                .submit(task(
                        "running",
                        () -> {
                            running.countDown();
                            try {
                                never.await();
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        },
                        reported,
                        false));
        running.await();
        brokers.dispatcher().submit(task("first", () -> {}, reported, true));
        brokers.dispatcher().submit(task("second", () -> {}, reported, false));

        assertThatThrownBy(brokers::close).isInstanceOf(InternalError.class);

        assertThat(reported).containsExactly("first", "second");
        assertThatThrownBy(() -> brokers.get("main")
                        .publisher()
                        .publishNow(OutboundMessage.builder("t").build()))
                .isInstanceOf(MqttDeliveryException.class)
                .hasMessageContaining("is closed");
    }

    private static AfterCommitDispatcher.Task task(String id, Runnable run, List<String> reported, boolean fatal) {
        return new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                run.run();
            }

            @Override
            public String description() {
                return id;
            }

            @Override
            public void onAbandoned(RuntimeException reason) {
                reported.add(id);
                if (fatal) {
                    throw new InternalError("fatal");
                }
            }
        };
    }
}
