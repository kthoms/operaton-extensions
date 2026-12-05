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
package io.github.kthoms.operaton.connector.mqtt.broker;

import com.hivemq.client.mqtt.MqttClient;
import com.hivemq.client.mqtt.MqttGlobalPublishFilter;
import com.hivemq.client.mqtt.datatypes.MqttQos;
import com.hivemq.client.mqtt.mqtt3.Mqtt3AsyncClient;
import com.hivemq.client.mqtt.mqtt3.Mqtt3ClientBuilder;
import com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3ConnAckException;
import com.hivemq.client.mqtt.mqtt3.message.publish.Mqtt3Publish;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** An MQTT 3.1.1 connection. */
final class V3Session extends AbstractSession {

    private volatile Mqtt3AsyncClient client;

    V3Session(BrokerConfig config, String clientId, Consumer<ReceivedMessage> onMessage) {
        super(config, clientId, onMessage);
        this.client = newClient(0, false);
    }

    /** A client with its message flow, see V5Session. */
    private Mqtt3AsyncClient newClient(long epoch, boolean withFlow) {
        Mqtt3ClientBuilder builder = MqttClient.builder()
                .useMqttVersion3()
                .identifier(clientId)
                .serverHost(config.host())
                .serverPort(config.port());
        if (config.tls().enabled()) {
            builder = builder.sslConfig(TlsSupport.sslConfig(config));
        }
        if (config.username() != null) {
            var auth = builder.simpleAuth().username(config.username());
            if (config.password() != null) {
                auth = auth.password(config.password().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            builder = auth.applySimpleAuth();
        }
        Mqtt3AsyncClient created = builder.buildAsync();
        if (onMessage != null && withFlow) {
            // the message carries the epoch of the connection this client serves, not the one current when the
            // callback happens to run: a client serves exactly one connection
            created.publishes(MqttGlobalPublishFilter.ALL, p -> received(p, epoch), callbackExecutor(), true);
        }
        return created;
    }

    private void received(Mqtt3Publish publish, long epoch) {
        QosLevel qos = QosLevel.of(publish.getQos().getCode());
        sink().accept(new ReceivedMessage(
                publish.getTopic().toString(),
                publish.getPayloadAsBytes(),
                qos,
                publish.isRetain(),
                null,
                null,
                null,
                Map.of(),
                epoch,
                qos == QosLevel.AT_MOST_ONCE ? null : publish::acknowledge));
    }

    @Override
    CompletableFuture<?> doConnect(boolean cleanStart) {
        if (onMessage != null) {
            Mqtt3AsyncClient old = client; // see V5Session
            client = newClient(currentEpoch(), true);
            discard(old.disconnect());
        }
        return client.connectWith()
                .cleanSession(cleanStart)
                .keepAlive((int) config.keepAlive().toSeconds())
                .send();
    }

    @Override
    CompletableFuture<?> doSubscribe(String topicFilter, QosLevel qos) {
        return client.subscribeWith()
                .topicFilter(topicFilter)
                .qos(MqttQos.fromCode(qos.level()))
                .send();
    }

    @Override
    CompletableFuture<?> doPublish(OutboundMessage message) {
        if (message.hasProperties()) {
            throw new IllegalArgumentException(
                    "MQTT 3.1.1 has no message properties (content type, expiry, response topic, correlation data, user properties)");
        }
        return client.publish(Mqtt3Publish.builder()
                .topic(message.topic())
                .payload(message.payload())
                .qos(MqttQos.fromCode(message.qos().level()))
                .retain(message.retain())
                .build());
    }

    @Override
    CompletableFuture<?> doDisconnect() {
        return client.disconnect();
    }

    @Override
    public boolean isConnected() {
        return client.getState().isConnected();
    }

    @Override
    boolean isFatal(Throwable failure) {
        if (failure instanceof Mqtt3ConnAckException connAck) {
            return !"SERVER_UNAVAILABLE"
                    .equals(connAck.getMqttMessage().getReturnCode().name());
        }
        return failure instanceof com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3MessageException;
    }

    @Override
    String describe(Throwable failure) {
        if (failure instanceof Mqtt3ConnAckException connAck) {
            return "CONNACK " + connAck.getMqttMessage().getReturnCode();
        }
        if (failure instanceof com.hivemq.client.mqtt.mqtt3.exceptions.Mqtt3SubAckException subAck) {
            return "SUBACK " + subAck.getMqttMessage().getReturnCodes();
        }
        return failure.toString();
    }
}
