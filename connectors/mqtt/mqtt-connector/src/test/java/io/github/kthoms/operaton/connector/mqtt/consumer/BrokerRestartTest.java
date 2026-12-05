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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.EngineSupport;
import io.github.kthoms.operaton.connector.mqtt.MosquittoBroker;
import io.github.kthoms.operaton.connector.mqtt.MqttConnectorPlugin;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * The broker is stopped gracefully (SIGTERM: Mosquitto sends DISCONNECT, reason "server shutting down", to MQTT 5
 * clients) while poison messages are being dead-lettered, and started again: a server DISCONNECT is not a refusal, so
 * the consumer keeps running and dead-letters again after the recovery.
 */
class BrokerRestartTest {

    private static final int PORT = freePort();

    @SuppressWarnings("resource")
    private static final GenericContainer<?> BROKER = new GenericContainer<>(MosquittoBroker.IMAGE)
            .withExposedPorts(1883)
            .withCreateContainerCmdModifier(cmd -> cmd.withHostConfig(cmd.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindPort(PORT), new ExposedPort(1883)))))
            .withCopyToContainer(
                    Transferable.of("listener 1883\nallow_anonymous true\n"), "/mosquitto/config/mosquitto.conf")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

    static {
        BROKER.start();
    }

    static final MqttConnectorPlugin PLUGIN = EngineSupport.plugin(BrokerConfig.builder("main", BROKER.getHost())
            .port(PORT)
            .clientIdPrefix(MosquittoBroker.unique("restart"))
            .connectTimeout(Duration.ofSeconds(3))
            .publishTimeout(Duration.ofSeconds(3))
            .recoveryInterval(Duration.ofMillis(300))
            .build());

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void closePlugin() {
        PLUGIN.close();
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Mqtt5AsyncClient client(String prefix) {
        return MqttClient.builder()
                .useMqttVersion5()
                .identifier(MosquittoBroker.unique(prefix))
                .serverHost(BROKER.getHost())
                .serverPort(PORT)
                .buildAsync();
    }

    private static boolean reachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(BROKER.getHost(), PORT), 500);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Test
    @Deployment(resources = "bpmn/wait-task.bpmn")
    void aGracefulBrokerShutdownDuringDeadLetteringDoesNotStopTheConsumer() throws Exception {
        String topic = MosquittoBroker.unique("restart");
        String dlt = MosquittoBroker.unique("restart-dlt");
        MqttProcessConsumer consumer = MqttProcessConsumer.create(
                MqttSubscription.builder("restart")
                        .topicFilter(topic)
                        .startProcess("wait-task")
                        .businessKey("$.orderId") // the payload is not JSON: poison
                        .deadLetterTopic(dlt)
                        .prefetch(1)
                        .build(),
                PLUGIN.getBrokers().get("main"),
                engine.getRuntimeService(),
                Duration.ofSeconds(5));
        consumer.start();
        List<Mqtt5Publish> flowing = new CopyOnWriteArrayList<>();
        Mqtt5AsyncClient watcher = client("restart-watcher");
        Mqtt5AsyncClient sender = client("restart-sender");
        java.util.concurrent.atomic.AtomicBoolean sending = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread flood = new Thread(() -> {
            try {
                sender.connect().get(5, TimeUnit.SECONDS);
                while (sending.get()) {
                    sender.publishWith()
                            .topic(topic)
                            .payload("not json".getBytes(StandardCharsets.UTF_8))
                            .qos(MqttQos.AT_LEAST_ONCE)
                            .send();
                    Thread.sleep(2);
                }
            } catch (Exception stoppedWithTheBroker) {
                // expected once the broker goes down
            }
        });
        try {
            watcher.connect().get(5, TimeUnit.SECONDS);
            watcher.subscribeWith()
                    .topicFilter(dlt)
                    .qos(MqttQos.AT_LEAST_ONCE)
                    .callback(flowing::add)
                    .send()
                    .get(5, TimeUnit.SECONDS);
            flood.start();
            // the consumer is dead-lettering a steady stream of poison messages
            await().atMost(Duration.ofSeconds(15)).until(() -> flowing.size() >= 20);

            // stop gracefully in the middle of that, then start again on the same port
            BROKER.getDockerClient()
                    .stopContainerCmd(BROKER.getContainerId())
                    .withTimeout(10)
                    .exec();
            sending.set(false);
            await().atMost(Duration.ofSeconds(10)).until(() -> !reachable());
            BROKER.getDockerClient().startContainerCmd(BROKER.getContainerId()).exec();
            await().atMost(Duration.ofSeconds(30)).until(BrokerRestartTest::reachable);

            // never stopped: no failure, still running
            await().during(Duration.ofSeconds(3)).atMost(Duration.ofSeconds(8)).untilAsserted(() -> {
                assertThat(consumer.failures()).isEmpty();
                assertThat(consumer.isRunning()).isTrue();
            });

            // and it dead-letters again after the recovery
            List<Mqtt5Publish> dead = new CopyOnWriteArrayList<>();
            Mqtt5AsyncClient collector = client("restart-collector");
            collector.connect().get(10, TimeUnit.SECONDS);
            collector
                    .subscribeWith()
                    .topicFilter(dlt)
                    .qos(MqttQos.AT_LEAST_ONCE)
                    .callback(dead::add)
                    .send()
                    .get(10, TimeUnit.SECONDS);
            await().atMost(Duration.ofSeconds(30)).until(consumer::isConnected);
            Mqtt5AsyncClient again = client("restart-again");
            again.connect().get(10, TimeUnit.SECONDS);
            again.publishWith()
                    .topic(topic)
                    .payload("after the restart".getBytes(StandardCharsets.UTF_8))
                    .qos(MqttQos.AT_LEAST_ONCE)
                    .send()
                    .get(10, TimeUnit.SECONDS);
            await().atMost(Duration.ofSeconds(30))
                    .until(() -> dead.stream()
                            .anyMatch(m -> new String(m.getPayloadAsBytes(), StandardCharsets.UTF_8)
                                    .equals("after the restart")));
            assertThat(consumer.failures()).isEmpty();
            assertThat(consumer.isRunning()).isTrue();
            again.disconnect();
            collector.disconnect();
        } finally {
            sending.set(false);
            consumer.close();
        }
    }
}
