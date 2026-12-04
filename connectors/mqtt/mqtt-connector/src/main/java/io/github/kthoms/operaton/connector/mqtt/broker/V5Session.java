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
import com.hivemq.client.mqtt.mqtt5.Mqtt5AsyncClient;
import com.hivemq.client.mqtt.mqtt5.Mqtt5ClientBuilder;
import com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserProperties;
import com.hivemq.client.mqtt.mqtt5.datatypes.Mqtt5UserPropertiesBuilder;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5ConnAckException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubAckException;
import com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5PubRecException;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5Publish;
import com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PublishBuilder;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** An MQTT 5 connection. */
final class V5Session extends AbstractSession {

    /** The largest packet MQTT allows (268,435,455 remaining length bytes plus the fixed header). */
    private static final long MAX_PACKET_SIZE = 268_435_460L;

    private volatile Mqtt5AsyncClient client;

    private final int maximumPacketSize;

    V5Session(BrokerConfig config, String clientId, Consumer<ReceivedMessage> onMessage, long maximumPacketSize) {
        super(config, clientId, onMessage);
        this.maximumPacketSize = (int) Math.min(Math.max(maximumPacketSize, 0), MAX_PACKET_SIZE);
        this.client = newClient(0, false);
    }

    /**
     * A client with its message flow: one flow for every subscription of the connection; QoS 1 and 2 are acknowledged
     * by the owner; on this session's own thread, see AbstractSession.
     */
    private Mqtt5AsyncClient newClient(long epoch, boolean withFlow) {
        Mqtt5ClientBuilder builder = MqttClient.builder()
                .useMqttVersion5()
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
        Mqtt5AsyncClient created = builder.buildAsync();
        if (onMessage != null && withFlow) {
            // the message carries the epoch of the connection this client serves, not the one current when the
            // callback happens to run: a client serves exactly one connection
            created.publishes(MqttGlobalPublishFilter.ALL, p -> received(p, epoch), callbackExecutor(), true);
        }
        return created;
    }

    private void received(Mqtt5Publish publish, long epoch) {
        Map<String, String> user = new LinkedHashMap<>();
        publish.getUserProperties()
                .asList()
                .forEach(p -> user.put(p.getName().toString(), p.getValue().toString()));
        QosLevel qos = QosLevel.of(publish.getQos().getCode());
        sink().accept(new ReceivedMessage(
                publish.getTopic().toString(),
                publish.getPayloadAsBytes(),
                qos,
                publish.isRetain(),
                publish.getContentType().map(Object::toString).orElse(null),
                publish.getCorrelationData().map(V5Session::bytes).orElse(null),
                publish.getResponseTopic().map(Object::toString).orElse(null),
                Map.copyOf(user),
                epoch,
                qos == QosLevel.AT_MOST_ONCE ? null : publish::acknowledge));
    }

    private static byte[] bytes(java.nio.ByteBuffer buffer) {
        byte[] copy = new byte[buffer.remaining()];
        buffer.duplicate().get(copy);
        return copy;
    }

    @Override
    CompletableFuture<?> doConnect(boolean cleanStart) {
        if (onMessage != null) {
            // every connect of a subscription session uses a fresh client with its own message flow: the client
            // library ends its flows when the broker has no session for the client any more (a broker restart
            // without persistence, a clean start) and the callback API cannot register the flow again; and the
            // epoch is fixed per client, see newClient
            Mqtt5AsyncClient old = client;
            client = newClient(currentEpoch(), true);
            discard(old.disconnect());
        }
        var connect = client.connectWith();
        if (maximumPacketSize > 0) {
            // the broker then does not send a larger packet to this client at all
            connect =
                    connect.restrictions().maximumPacketSize(maximumPacketSize).applyRestrictions();
        }
        return connect.cleanStart(cleanStart)
                .keepAlive((int) config.keepAlive().toSeconds())
                .sessionExpiryInterval(cleanStart ? 0 : config.sessionExpiry().toSeconds())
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
        Mqtt5PublishBuilder.Complete builder = Mqtt5Publish.builder()
                .topic(message.topic())
                .payload(message.payload())
                .qos(MqttQos.fromCode(message.qos().level()))
                .retain(message.retain());
        if (message.utf8Text()) {
            builder.payloadFormatIndicator(
                    com.hivemq.client.mqtt.mqtt5.message.publish.Mqtt5PayloadFormatIndicator.UTF_8);
        }
        if (message.contentType() != null) {
            builder.contentType(message.contentType());
        }
        if (message.messageExpiry() != null) {
            builder.messageExpiryInterval(message.messageExpiry().toSeconds());
        }
        if (message.responseTopic() != null) {
            builder.responseTopic(message.responseTopic());
        }
        if (message.correlationData() != null) {
            builder.correlationData(message.correlationData());
        }
        if (!message.userProperties().isEmpty()) {
            Mqtt5UserPropertiesBuilder properties = Mqtt5UserProperties.builder();
            message.userProperties().forEach(properties::add);
            builder.userProperties(properties.build());
        }
        return client.publish(builder.build()).thenApply(result -> {
            result.getError().ifPresent(error -> {
                throw new java.util.concurrent.CompletionException(error);
            });
            return result;
        });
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
        return Mqtt5Failures.isFatal(failure);
    }

    @Override
    String describe(Throwable failure) {
        if (failure instanceof Mqtt5ConnAckException connAck) {
            return "CONNACK " + connAck.getMqttMessage().getReasonCode()
                    + connAck.getMqttMessage()
                            .getReasonString()
                            .map(s -> " (" + s + ")")
                            .orElse("");
        }
        if (failure instanceof Mqtt5PubAckException pubAck) {
            return "PUBACK " + pubAck.getMqttMessage().getReasonCode()
                    + pubAck.getMqttMessage()
                            .getReasonString()
                            .map(s -> " (" + s + ")")
                            .orElse("");
        }
        if (failure instanceof Mqtt5PubRecException pubRec) {
            return "PUBREC " + pubRec.getMqttMessage().getReasonCode()
                    + pubRec.getMqttMessage()
                            .getReasonString()
                            .map(s -> " (" + s + ")")
                            .orElse("");
        }
        if (failure instanceof com.hivemq.client.mqtt.mqtt5.exceptions.Mqtt5SubAckException subAck) {
            return "SUBACK " + subAck.getMqttMessage().getReasonCodes()
                    + subAck.getMqttMessage()
                            .getReasonString()
                            .map(s -> " (" + s + ")")
                            .orElse("");
        }
        return failure.toString();
    }
}
