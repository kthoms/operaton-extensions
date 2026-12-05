/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.broker;

import io.github.kthoms.operaton.connector.amqp.publisher.DeliveryFailureHandler;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The named brokers of one engine. {@link #get(String)} resolves the broker of a BPMN task or subscription: by
 * name, or, when no name is given, the default broker (the only one, or the one named by {@code defaultBroker}).
 * Immutable map; the brokers connect lazily. Thread-safe.
 */
public final class AmqpBrokers implements AutoCloseable {

    private final Map<String, AmqpBroker> brokers;
    private final String defaultName;

    /**
     * @param configs the broker settings by logical name
     * @param defaultName the broker used when none is named; may be {@code null} when there is exactly one broker
     * @param failureHandler handles failed publishes after commit
     * @throws IllegalArgumentException when there is no broker, the default is unknown or ambiguous
     */
    public AmqpBrokers(Map<String, BrokerConfig> configs, String defaultName, DeliveryFailureHandler failureHandler) {
        Objects.requireNonNull(configs, "configs");
        if (configs.isEmpty()) {
            throw new IllegalArgumentException("AMQP connector: at least one broker must be configured");
        }
        Map<String, AmqpBroker> created = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (!name.equals(config.name())) {
                throw new IllegalArgumentException(
                        "AMQP connector: broker key '%s' differs from its name '%s'".formatted(name, config.name()));
            }
            created.put(name, new AmqpBroker(config, failureHandler));
        });
        if (defaultName != null && !defaultName.isBlank()) {
            if (!created.containsKey(defaultName)) {
                throw new IllegalArgumentException("AMQP connector: default broker '%s' is not configured; brokers: %s"
                        .formatted(defaultName, created.keySet()));
            }
            this.defaultName = defaultName;
        } else if (created.size() == 1) {
            this.defaultName = created.keySet().iterator().next();
        } else {
            this.defaultName = null;
        }
        this.brokers = Map.copyOf(created);
    }

    /**
     * The broker with this name, or the default broker for a {@code null} or blank name.
     *
     * @throws IllegalArgumentException when the name is unknown, or no name is given and there is no default
     */
    public AmqpBroker get(String name) {
        if (name == null || name.isBlank()) {
            if (defaultName == null) {
                throw new IllegalArgumentException(
                        "AMQP connector: several brokers are configured %s: name one (parameter 'broker') or set the default broker"
                                .formatted(names()));
            }
            return brokers.get(defaultName);
        }
        AmqpBroker broker = brokers.get(name);
        if (broker == null) {
            throw new IllegalArgumentException(
                    "AMQP connector: unknown broker '%s'; configured: %s".formatted(name, names()));
        }
        return broker;
    }

    public List<String> names() {
        return brokers.keySet().stream().sorted().toList();
    }

    public Collection<AmqpBroker> all() {
        return brokers.values();
    }

    /** Closes every broker. */
    @Override
    public void close() {
        brokers.values().forEach(AmqpBroker::close);
    }
}
