/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.broker;

import io.github.kthoms.operaton.connector.amqp.publisher.AfterCommitDispatcher;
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
    private final AfterCommitDispatcher dispatcher;

    /**
     * @param configs the broker settings by logical name
     * @param defaultName the broker used when none is named; may be {@code null} when there is exactly one broker
     * @param failureHandler handles failed publishes after commit
     * @throws IllegalArgumentException when there is no broker, the default is unknown or ambiguous
     */
    public AmqpBrokers(Map<String, BrokerConfig> configs, String defaultName, DeliveryFailureHandler failureHandler) {
        this(configs, defaultName, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param configs the broker settings by logical name
     * @param defaultName the broker used when none is named; may be {@code null} when there is exactly one broker
     * @param failureHandler handles failed publishes after commit
     * @param dispatcher the sender threads of after-commit publishes, shared by all brokers; owned by this object from
     *     now on (drained by {@link #close()} before the brokers close, also closed when the configuration is invalid)
     * @throws IllegalArgumentException when there is no broker, the default is unknown or ambiguous
     */
    public AmqpBrokers(
            Map<String, BrokerConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            Objects.requireNonNull(configs, "configs");
            if (configs.isEmpty()) {
                throw new IllegalArgumentException("AMQP connector: at least one broker must be configured");
            }
            Map<String, AmqpBroker> created = new LinkedHashMap<>();
            configs.forEach((name, config) -> {
                if (!name.equals(config.name())) {
                    throw new IllegalArgumentException("AMQP connector: broker key '%s' differs from its name '%s'"
                            .formatted(name, config.name()));
                }
                created.put(name, new AmqpBroker(config, failureHandler, dispatcher));
            });
            if (defaultName != null && !defaultName.isBlank()) {
                if (!created.containsKey(defaultName)) {
                    throw new IllegalArgumentException(
                            "AMQP connector: default broker '%s' is not configured; brokers: %s"
                                    .formatted(defaultName, created.keySet()));
                }
                this.defaultName = defaultName;
            } else if (created.size() == 1) {
                this.defaultName = created.keySet().iterator().next();
            } else {
                this.defaultName = null;
            }
            this.brokers = Map.copyOf(created);
        } catch (RuntimeException e) {
            // the dispatcher is owned by the object that is not going to exist
            dispatcher.close();
            throw e;
        }
        this.dispatcher = dispatcher;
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

    /**
     * Publishes the queued after-commit messages (at most the dispatcher's shutdown timeout; the rest is reported to
     * the failure handler), then closes every broker.
     */
    @Override
    public void close() {
        try {
            dispatcher.close();
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                brokers.values().forEach(AmqpBroker::close);
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        brokers.values().forEach(AmqpBroker::close);
    }
}
