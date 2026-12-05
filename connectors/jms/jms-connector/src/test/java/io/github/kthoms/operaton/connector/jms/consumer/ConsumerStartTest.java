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
package io.github.kthoms.operaton.connector.jms.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.jms.ArtemisBroker;
import io.github.kthoms.operaton.connector.jms.EngineSupport;
import io.github.kthoms.operaton.connector.jms.JmsConnectorPlugin;
import io.github.kthoms.operaton.connector.jms.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.jms.broker.JmsConnectionException;
import jakarta.jms.ConnectionFactory;
import jakarta.jms.JMSRuntimeException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** What {@code start()} does when the broker is not (yet) usable. */
class ConsumerStartTest {

    static final AtomicBoolean DOWN = new AtomicBoolean();

    static final JmsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private JmsProcessConsumer consumer;

    private static JmsConnectorPlugin plugin() {
        ConnectionFactory real = ArtemisBroker.factory();
        // the real broker, unreachable while DOWN is set
        ConnectionFactory flaky = (ConnectionFactory) Proxy.newProxyInstance(
                ConnectionFactory.class.getClassLoader(),
                new Class<?>[] {ConnectionFactory.class},
                (proxy, method, args) -> {
                    if (DOWN.get() && method.getName().equals("createContext")) {
                        throw new JMSRuntimeException("broker unreachable (test)");
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        JmsConnectorPlugin plugin = new JmsConnectorPlugin();
        plugin.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", flaky)
                        .recoveryInterval(Duration.ofMillis(300))
                        .build()));
        plugin.setAutoStartConsumers(false);
        return plugin;
    }

    @AfterEach
    void stop() {
        DOWN.set(false);
        if (consumer != null) {
            consumer.close();
        }
    }

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void unreachableBrokerDoesNotFailTheStartAndTheConsumerConnectsWhenItIsBack() {
        String queue = ArtemisBroker.unique("late-broker");
        DOWN.set(true);
        consumer = JmsProcessConsumer.create(
                JmsSubscription.builder("late")
                        .queue(queue)
                        .startProcess("wait-task")
                        .businessKey("$.orderId")
                        .build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));

        consumer.start();

        assertThat(consumer.isRunning()).isTrue();
        assertThat(consumer.failures()).isEmpty();
        ArtemisBroker.send(queue, "{\"orderId\":\"o-late\"}");
        DOWN.set(false);
        await().atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("o-late")
                                .count())
                        .isEqualTo(1));
    }

    @Test
    void rejectedCredentialsStillFailTheStartLoudly() {
        JmsConnectorPlugin wrong = new JmsConnectorPlugin();
        wrong.setBrokers(Map.of(
                "main",
                BrokerConfig.builder("main", ArtemisBroker.factoryWithoutCredentials())
                        .username("nobody")
                        .password("wrong")
                        .build()));
        try {
            JmsProcessConsumer rejected = JmsProcessConsumer.create(
                    JmsSubscription.builder("rejected")
                            .queue(ArtemisBroker.unique("rejected"))
                            .startProcess("wait-task")
                            .build(),
                    wrong.getBrokers().get("main"),
                    engine.getRuntimeService(),
                    Duration.ofSeconds(1));

            assertThatThrownBy(rejected::start)
                    .isInstanceOf(JmsConnectionException.class)
                    .hasMessageContaining("Cannot connect to JMS broker 'main'");
            assertThat(rejected.isRunning()).isFalse();
        } finally {
            wrong.close();
        }
    }
}
