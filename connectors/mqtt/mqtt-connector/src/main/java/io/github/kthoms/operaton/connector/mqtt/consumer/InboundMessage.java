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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.mqtt.QosLevel;
import io.github.kthoms.operaton.connector.mqtt.internal.Values;
import java.util.Map;

/**
 * A decoded MQTT message, the input of the mappings. The body is the payload as UTF-8 text. Not thread-safe (one
 * message is handled by one thread).
 */
public final class InboundMessage {

    private final String topic;
    private final QosLevel qos;
    private final boolean retained;
    private final String contentType;
    private final String correlationData;
    private final String responseTopic;
    private final Map<String, String> userProperties;
    private final String body;
    private JsonNode json;

    public InboundMessage(
            String topic,
            QosLevel qos,
            boolean retained,
            String contentType,
            String correlationData,
            String responseTopic,
            Map<String, String> userProperties,
            String body) {
        this.topic = topic;
        this.qos = qos;
        this.retained = retained;
        this.contentType = contentType;
        this.correlationData = correlationData;
        this.responseTopic = responseTopic;
        this.userProperties = Map.copyOf(userProperties);
        this.body = body;
    }

    public String topic() {
        return topic;
    }

    /** The topic level with this index (0 is the first); {@code null} when the topic has fewer levels. */
    public String topicLevel(int index) {
        String[] levels = topic.split("/", -1);
        return index >= 0 && index < levels.length ? levels[index] : null;
    }

    public QosLevel qos() {
        return qos;
    }

    public boolean retained() {
        return retained;
    }

    /** MQTT 5 content type, {@code null} when absent (always with MQTT 3.1.1). */
    public String contentType() {
        return contentType;
    }

    /** MQTT 5 correlation data as UTF-8 text, {@code null} when absent or not text. */
    public String correlationData() {
        return correlationData;
    }

    /** MQTT 5 response topic, {@code null} when absent. */
    public String responseTopic() {
        return responseTopic;
    }

    /** MQTT 5 user properties. */
    public Map<String, String> userProperties() {
        return userProperties;
    }

    /** The user property as text; {@code null} when absent. */
    public String property(String name) {
        return userProperties.get(name);
    }

    public String body() {
        return body;
    }

    /** The topic, for log and error messages (never the payload). */
    public String describe() {
        return "topic '" + topic + "'";
    }

    /**
     * The body parsed as JSON (once).
     *
     * @throws MappingException when the body is empty or not JSON
     */
    JsonNode json() {
        if (json == null) {
            if (body == null || body.isBlank()) {
                throw new MappingException("message from %s has an empty body, not JSON".formatted(describe()));
            }
            try {
                json = Values.MAPPER.readTree(body);
            } catch (JsonProcessingException e) {
                throw new MappingException(
                        "message from %s: the body is not valid JSON (%s)"
                                .formatted(describe(), Values.describeJsonError(e)),
                        e);
            }
            if (json == null) {
                throw new MappingException("message from %s: the body is empty, not JSON".formatted(describe()));
            }
        }
        return json;
    }
}
