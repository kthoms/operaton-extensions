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

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5BlockingClient;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/** One real Eclipse Mosquitto broker per test JVM, started on first use, plus helpers to talk to it. */
public final class MosquittoBroker {

    /** The broker image, pinned so that a broker update cannot change what the tests prove. */
    public static final String IMAGE = "eclipse-mosquitto:2.1.4-alpine";

    /** Port 1883 accepts anyone, port 1884 only the user {@code alice} with the password {@code secret}. */
    private static final String CONFIG = """
            per_listener_settings true
            listener 1883
            allow_anonymous true
            listener 1884
            allow_anonymous false
            password_file /mosquitto/config/passwd
            """;

    private static final String PASSWD =
            "alice:$7$20000$BfVkDgIoAU0tUWkJ+BPnNl75dlxhcZXw/pIgk+8VkeGQwwlz0zHXyUpc8XBVckYfcAzR5G7hBGCJVe8AylHhnw==$bLtbXPdgAUoNWU1gRXg3lL7jYIY4cMCfoCBeu1rnyLINJ5Aq3vytvDz5S+j2LPyTT0nsql7JWGIDC6cL0cGrPg==\n";

    private static final GenericContainer<?> CONTAINER = new GenericContainer<>(IMAGE)
            .withExposedPorts(1883, 1884)
            .withCopyToContainer(Transferable.of(CONFIG), "/mosquitto/config/mosquitto.conf")
            .withCopyToContainer(Transferable.of(PASSWD), "/mosquitto/config/passwd")
            .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));

    static {
        CONTAINER.start();
    }

    private MosquittoBroker() {}

    public static String host() {
        return CONTAINER.getHost();
    }

    public static int port() {
        return CONTAINER.getMappedPort(1883);
    }

    public static int securedPort() {
        return CONTAINER.getMappedPort(1884);
    }

    public static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public static BrokerConfig.Builder builder(String name) {
        return BrokerConfig.builder(name, host())
                .port(port())
                .clientIdPrefix(unique("it"))
                .connectTimeout(Duration.ofSeconds(5))
                .publishTimeout(Duration.ofSeconds(5))
                .recoveryInterval(Duration.ofMillis(300));
    }

    public static BrokerConfig config(String name) {
        return builder(name).build();
    }

    public static BrokerConfig config(String name, MqttVersion version) {
        return builder(name).version(version).build();
    }

    private static Mqtt5BlockingClient newClient(String id) {
        return MqttClient.builder()
                .useMqttVersion5()
                .identifier(id)
                .serverHost(host())
                .serverPort(port())
                .buildBlocking();
    }

    /** Publishes with an independent client and waits for the broker's acknowledgement. */
    public static void publish(String topic, String payload, int qos, boolean retain, Map<String, String> user) {
        publishBytes(topic, payload.getBytes(StandardCharsets.UTF_8), qos, retain, user);
    }

    public static void publishBytes(String topic, byte[] payload, int qos, boolean retain, Map<String, String> user) {
        Mqtt5BlockingClient client = newClient(unique("sender"));
        client.connect();
        try {
            var builder = Mqtt5Publish.builder()
                    .topic(topic)
                    .payload(payload)
                    .qos(MqttQos.fromCode(qos))
                    .retain(retain);
            if (!user.isEmpty()) {
                var props = com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserProperties.builder();
                user.forEach(props::add);
                builder.userProperties(props.build());
            }
            client.publish(builder.build());
        } finally {
            client.disconnect();
        }
    }

    public static void publish(String topic, String payload) {
        publish(topic, payload, 1, false, Map.of());
    }

    /** Removes a retained message. */
    public static void clearRetained(String topic) {
        publishBytes(topic, new byte[0], 1, true, Map.of());
    }

    /** Subscribes with an independent client and collects what arrives. */
    public static Collector collect(String topicFilter) {
        return new Collector(topicFilter);
    }

    /**
     * Connects a second client with the identifier of another one, which makes the broker close the other client's
     * connection (session takeover), then disconnects again keeping the session.
     */
    public static void dropConnectionOf(String clientId) {
        Mqtt5BlockingClient rogue = newClient(clientId);
        rogue.connectWith().cleanStart(false).sessionExpiryInterval(86400).send();
        rogue.disconnect();
    }

    /** The messages that arrived on a topic filter. */
    public static final class Collector implements AutoCloseable {
        private final Mqtt5AsyncClient client;
        private final List<Mqtt5Publish> messages = new CopyOnWriteArrayList<>();

        private Collector(String topicFilter) {
            client = MqttClient.builder()
                    .useMqttVersion5()
                    .identifier(unique("collector"))
                    .serverHost(host())
                    .serverPort(port())
                    .buildAsync();
            client.connect().join();
            client.subscribeWith()
                    .topicFilter(topicFilter)
                    .qos(MqttQos.EXACTLY_ONCE)
                    .callback(messages::add)
                    .send()
                    .join();
        }

        public List<Mqtt5Publish> messages() {
            return List.copyOf(messages);
        }

        public static String text(Mqtt5Publish publish) {
            return new String(publish.getPayloadAsBytes(), StandardCharsets.UTF_8);
        }

        public static String property(Mqtt5Publish publish, String name) {
            return publish.getUserProperties().asList().stream()
                    .filter(p -> p.getName().toString().equals(name))
                    .map(p -> p.getValue().toString())
                    .findFirst()
                    .orElse(null);
        }

        @Override
        public void close() {
            client.disconnect().join();
        }
    }
}
