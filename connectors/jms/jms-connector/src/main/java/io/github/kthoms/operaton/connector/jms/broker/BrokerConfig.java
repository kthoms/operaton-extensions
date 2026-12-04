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
package io.github.kthoms.operaton.connector.jms.broker;

import jakarta.jms.ConnectionFactory;
import java.time.Duration;
import java.util.Objects;

/**
 * One named broker: the application's {@link ConnectionFactory} (any provider) and the credentials to use with it.
 * Immutable and validated on construction. {@link #toString()} and {@link #describe()} never show the password.
 *
 * @param name logical name, used in BPMN ({@code broker} parameter) and subscriptions
 * @param connectionFactory the factory that opens the connection; its own configuration (URL, TLS, failover,
 *     pooling) is the application's business
 * @param username user for {@code createContext(user, password)}; {@code null} to use the factory's own credentials
 * @param password password for the user; {@code null} when no user is set
 * @param recoveryInterval pause between attempts of a consumer to reopen a lost connection
 */
public record BrokerConfig(
        String name, ConnectionFactory connectionFactory, String username, String password, Duration recoveryInterval) {

    /** Default pause between recovery attempts. */
    public static final Duration DEFAULT_RECOVERY_INTERVAL = Duration.ofSeconds(5);

    public BrokerConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("JMS broker: the name must not be blank");
        }
        Objects.requireNonNull(connectionFactory, "connectionFactory of JMS broker '" + name + "'");
        if (username != null && username.isBlank()) {
            username = null;
        }
        if (username == null && password != null) {
            throw new IllegalArgumentException("JMS broker '%s': a password needs a username".formatted(name));
        }
        if (recoveryInterval == null || recoveryInterval.isZero() || recoveryInterval.isNegative()) {
            throw new IllegalArgumentException("JMS broker '%s': recoveryInterval must be positive".formatted(name));
        }
    }

    /** A builder for broker {@code name} on {@code connectionFactory}. */
    public static Builder builder(String name, ConnectionFactory connectionFactory) {
        return new Builder(name, connectionFactory);
    }

    /** {@code name (factory class)}, for log and error messages. */
    public String describe() {
        return "'%s' (%s)".formatted(name, connectionFactory.getClass().getSimpleName());
    }

    @Override
    public String toString() {
        return "BrokerConfig[" + describe() + (username == null ? "" : ", user " + username) + "]";
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final String name;
        private final ConnectionFactory connectionFactory;
        private String username;
        private String password;
        private Duration recoveryInterval = DEFAULT_RECOVERY_INTERVAL;

        private Builder(String name, ConnectionFactory connectionFactory) {
            this.name = name;
            this.connectionFactory = connectionFactory;
        }

        public Builder username(String username) {
            this.username = username;
            return this;
        }

        public Builder password(String password) {
            this.password = password;
            return this;
        }

        public Builder recoveryInterval(Duration recoveryInterval) {
            this.recoveryInterval = recoveryInterval;
            return this;
        }

        public BrokerConfig build() {
            return new BrokerConfig(name, connectionFactory, username, password, recoveryInterval);
        }
    }
}
