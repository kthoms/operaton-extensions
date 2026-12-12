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

import io.github.kthoms.operaton.connector.mqtt.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The named brokers of one engine. {@link #get(String)} resolves the broker of a BPMN task or subscription: by name,
 * or, when no name is given, the default broker (the only one, or the one named by {@code defaultBroker}). Immutable
 * map; the brokers connect lazily. Thread-safe.
 */
public final class MqttBrokers implements AutoCloseable {

    private final Map<String, MqttBroker> brokers;
    private final String defaultName;
    private final AfterCommitDispatcher dispatcher;

    /**
     * Brokers with a default {@link AfterCommitDispatcher}.
     *
     * @param configs the broker settings by logical name
     * @param defaultName the broker used when none is named; may be {@code null} when there is exactly one broker
     * @param failureHandler handles failed publishes after commit
     * @throws IllegalArgumentException when there is no broker, the default is unknown or ambiguous
     */
    public MqttBrokers(Map<String, BrokerConfig> configs, String defaultName, DeliveryFailureHandler failureHandler) {
        this(configs, defaultName, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param configs the broker settings by logical name
     * @param defaultName the broker used when none is named; may be {@code null} when there is exactly one broker
     * @param failureHandler handles failed publishes after commit
     * @param dispatcher the sender threads of after-commit publishes, shared by all brokers; owned by this object from
     *     now on and closed with it (also when the arguments are rejected)
     * @throws IllegalArgumentException when there is no broker, the default is unknown or ambiguous
     */
    public MqttBrokers(
            Map<String, BrokerConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            this.brokers = build(configs, defaultName, failureHandler, dispatcher);
        } catch (RuntimeException e) {
            dispatcher.close();
            throw e;
        }
        this.defaultName = defaultName(this.brokers, defaultName);
    }

    private static Map<String, MqttBroker> build(
            Map<String, BrokerConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        Objects.requireNonNull(configs, "configs");
        if (configs.isEmpty()) {
            throw new IllegalArgumentException("MQTT connector: at least one broker must be configured");
        }
        Map<String, MqttBroker> created = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (!name.equals(config.name())) {
                throw new IllegalArgumentException(
                        "MQTT connector: broker key '%s' differs from its name '%s'".formatted(name, config.name()));
            }
            created.put(name, new MqttBroker(config, failureHandler, dispatcher));
        });
        if (defaultName != null && !defaultName.isBlank() && !created.containsKey(defaultName)) {
            throw new IllegalArgumentException("MQTT connector: default broker '%s' is not configured; brokers: %s"
                    .formatted(defaultName, created.keySet()));
        }
        return Map.copyOf(created);
    }

    private static String defaultName(Map<String, MqttBroker> brokers, String defaultName) {
        if (defaultName != null && !defaultName.isBlank()) {
            return defaultName;
        }
        return brokers.size() == 1 ? brokers.keySet().iterator().next() : null;
    }

    /**
     * The broker with this name, or the default broker for a {@code null} or blank name.
     *
     * @throws IllegalArgumentException when the name is unknown, or no name is given and there is no default
     */
    public MqttBroker get(String name) {
        if (name == null || name.isBlank()) {
            if (defaultName == null) {
                throw new IllegalArgumentException(
                        "MQTT connector: several brokers are configured %s: name one (parameter 'broker') or set the default broker"
                                .formatted(names()));
            }
            return brokers.get(defaultName);
        }
        MqttBroker broker = brokers.get(name);
        if (broker == null) {
            throw new IllegalArgumentException(
                    "MQTT connector: unknown broker '%s'; configured: %s".formatted(name, names()));
        }
        return broker;
    }

    public List<String> names() {
        return brokers.keySet().stream().sorted().toList();
    }

    public Collection<MqttBroker> all() {
        return brokers.values();
    }

    /** The sender threads of after-commit publishes, shared by all brokers. */
    public AfterCommitDispatcher dispatcher() {
        return dispatcher;
    }

    /**
     * Stops the after-commit sender threads first (waiting for pending sends, bounded; abandoned messages are
     * reported), then closes every broker's publisher connection. Idempotent.
     */
    @Override
    public void close() {
        try {
            dispatcher.close();
        } finally {
            brokers.values().forEach(MqttBroker::close);
        }
    }
}
