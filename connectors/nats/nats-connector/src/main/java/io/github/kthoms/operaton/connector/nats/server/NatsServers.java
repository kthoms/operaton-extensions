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
package io.github.kthoms.operaton.connector.nats.server;

import io.github.kthoms.operaton.connector.nats.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The named servers of one engine. {@link #get(String)} resolves the server of a BPMN task or subscription: by
 * name, or, when no name is given, the default server (the only one, or the one named by {@code defaultServer}).
 * Immutable map; the servers connect lazily. Thread-safe.
 */
public final class NatsServers implements AutoCloseable {

    private final Map<String, NatsServer> servers;
    private final String defaultName;
    private final AfterCommitDispatcher dispatcher;

    /**
     * Servers with a default {@link AfterCommitDispatcher}.
     *
     * @param configs the server settings by logical name
     * @param defaultName the server used when none is named; may be {@code null} when there is exactly one server
     * @param failureHandler handles failed publishes after commit
     * @throws IllegalArgumentException when there is no server, the default is unknown or ambiguous
     */
    public NatsServers(Map<String, ServerConfig> configs, String defaultName, DeliveryFailureHandler failureHandler) {
        this(configs, defaultName, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param configs the server settings by logical name
     * @param defaultName the server used when none is named; may be {@code null} when there is exactly one server
     * @param failureHandler handles failed publishes after commit
     * @param dispatcher the sender threads of after-commit publishes, shared by all servers; owned by this object from
     *     now on and closed with it (also when the arguments are rejected)
     * @throws IllegalArgumentException when there is no server, the default is unknown or ambiguous
     */
    public NatsServers(
            Map<String, ServerConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        try {
            this.servers = build(configs, defaultName, failureHandler, dispatcher);
        } catch (RuntimeException e) {
            dispatcher.close();
            throw e;
        }
        this.defaultName = defaultName(this.servers, defaultName);
    }

    private static Map<String, NatsServer> build(
            Map<String, ServerConfig> configs,
            String defaultName,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        Objects.requireNonNull(configs, "configs");
        if (configs.isEmpty()) {
            throw new IllegalArgumentException("NATS connector: at least one server must be configured");
        }
        Map<String, NatsServer> created = new LinkedHashMap<>();
        configs.forEach((name, config) -> {
            if (!name.equals(config.name())) {
                throw new IllegalArgumentException(
                        "NATS connector: server key '%s' differs from its name '%s'".formatted(name, config.name()));
            }
            created.put(name, new NatsServer(config, failureHandler, dispatcher));
        });
        if (defaultName != null && !defaultName.isBlank() && !created.containsKey(defaultName)) {
            throw new IllegalArgumentException("NATS connector: default server '%s' is not configured; servers: %s"
                    .formatted(defaultName, created.keySet()));
        }
        return Map.copyOf(created);
    }

    private static String defaultName(Map<String, NatsServer> servers, String defaultName) {
        if (defaultName != null && !defaultName.isBlank()) {
            return defaultName;
        }
        return servers.size() == 1 ? servers.keySet().iterator().next() : null;
    }

    /**
     * The server with this name, or the default server for a {@code null} or blank name.
     *
     * @throws IllegalArgumentException when the name is unknown, or no name is given and there is no default
     */
    public NatsServer get(String name) {
        if (name == null || name.isBlank()) {
            if (defaultName == null) {
                throw new IllegalArgumentException(
                        "NATS connector: several servers are configured %s: name one (parameter 'server') or set the default server"
                                .formatted(names()));
            }
            return servers.get(defaultName);
        }
        NatsServer server = servers.get(name);
        if (server == null) {
            throw new IllegalArgumentException(
                    "NATS connector: the server named in parameter 'server' is not configured; configured: %s"
                            .formatted(names()));
        }
        return server;
    }

    public List<String> names() {
        return servers.keySet().stream().sorted().toList();
    }

    public Collection<NatsServer> all() {
        return servers.values();
    }

    /** The sender threads of after-commit publishes, shared by all servers. */
    public AfterCommitDispatcher dispatcher() {
        return dispatcher;
    }

    /**
     * Stops the after-commit sender threads first (waiting for pending sends, bounded; abandoned messages are
     * reported), then closes every server. Idempotent.
     */
    @Override
    public void close() {
        try {
            dispatcher.close();
        } finally {
            servers.values().forEach(NatsServer::close);
        }
    }
}
