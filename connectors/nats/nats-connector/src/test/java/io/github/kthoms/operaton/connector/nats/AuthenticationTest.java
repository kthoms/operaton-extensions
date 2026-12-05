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
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.consumer.NatsProcessConsumer;
import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.nats.publisher.NatsDeliveryException;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsConnectionException;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** A server that requires a user and password: wrong credentials are fatal and never shown. */
class AuthenticationTest {

    private static final GenericContainer<?> SECURED = new GenericContainer<>(
                    DockerImageName.parse(NatsTestServer.IMAGE))
            .withCommand("-js", "--user", "alice", "--pass", "s3cr3t-pass")
            .withExposedPorts(4222)
            .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));

    static {
        SECURED.start();
    }

    static final NatsConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @AfterAll
    static void stopServer() {
        PLUGIN.close();
        SECURED.stop();
    }

    private static NatsServer server(String password) {
        return new NatsServer(
                ServerConfig.builder("secured")
                        .url("nats://" + SECURED.getHost() + ":" + SECURED.getMappedPort(4222))
                        .username("alice")
                        .password(password)
                        .connectionTimeout(Duration.ofSeconds(5))
                        .build(),
                DeliveryFailureHandler.logging());
    }

    @Test
    void rightCredentialsPublish() {
        try (NatsServer server = server("s3cr3t-pass")) {
            assertThat(server.publisher()
                            .sendNow(OutboundMessage.builder("a.b").text("x").build())
                            .jetStream())
                    .isFalse();
        }
    }

    @Test
    void wrongCredentialsAreAFatalConnectionFailureThatNamesNoPassword() {
        try (NatsServer server = server("wrong-pass")) {
            assertThatThrownBy(server::connection)
                    .isInstanceOfSatisfying(
                            NatsConnectionException.class,
                            e -> assertThat(e.isFatal()).isTrue())
                    .hasMessageNotContaining("wrong-pass")
                    .hasMessageNotContaining("s3cr3t-pass");

            assertThatThrownBy(() -> server.publisher()
                            .sendNow(OutboundMessage.builder("a.b").text("x").build()))
                    .isInstanceOf(NatsDeliveryException.class)
                    .hasMessageNotContaining("wrong-pass");
            assertThat(server.config().toString()).doesNotContain("wrong-pass").doesNotContain("alice:");
        }
    }

    @Test
    void aConsumerThatCannotAuthenticateFailsTheStartInsteadOfRetryingForever() {
        try (NatsServer server = server("wrong-pass")) {
            NatsProcessConsumer consumer = NatsProcessConsumer.create(
                    NatsSubscription.builder("secured").stream("S")
                            .durable("d")
                            .filterSubject("a.b")
                            .startProcess("p")
                            .deadLetterSubject("dlq.a")
                            .build(),
                    server,
                    engine.getRuntimeService(),
                    Duration.ofSeconds(1));

            assertThatThrownBy(consumer::start)
                    .isInstanceOfSatisfying(
                            NatsConnectionException.class,
                            e -> assertThat(e.isFatal()).isTrue());
            assertThat(consumer.isRunning()).isFalse();
        }
    }
}
