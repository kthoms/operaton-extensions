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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mqtt.broker.BrokerConfig;
import io.github.kthoms.operaton.connector.mqtt.broker.MqttBrokers;
import io.github.kthoms.operaton.connector.mqtt.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.mqtt.publisher.MqttDeliveryException;
import io.github.kthoms.operaton.connector.mqtt.publisher.OutboundMessage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * TLS against a real Mosquitto with a throw-away CA (see {@link TestPki}): a configured CA certificate or trust store
 * connects, the JVM's default trust store does not, a certificate for another host name is refused although the CA is
 * trusted, and a listener that demands a client certificate needs the configured key store.
 */
class TlsTest {

    private static final int SERVER_PORT = 8883;
    private static final int WRONG_HOST_PORT = 8884;
    private static final int MUTUAL_PORT = 8885;

    private static Path dir;
    private static TestPki pki;
    private static GenericContainer<?> broker;

    @BeforeAll
    static void startBroker() throws Exception {
        dir = Files.createTempDirectory("mqtt-tls-test");
        pki = new TestPki(dir);
        // the names the container can be reached by: localhost, and the Docker host when that is something else
        String dockerHost = DockerClientFactory.instance().dockerHostIpAddress();
        String san = "dns:localhost,ip:127.0.0.1"
                + (dockerHost.equals("localhost") || dockerHost.equals("127.0.0.1")
                        ? ""
                        : (dockerHost.matches("[0-9.]+") ? ",ip:" : ",dns:") + dockerHost);
        pki.issue("server", "serverAuth", san);
        pki.issue("wrong", "serverAuth", "dns:some.other.example");
        pki.issue("client", "clientAuth", "dns:client.example");

        String config = """
                per_listener_settings true
                listener 8883
                allow_anonymous true
                certfile /mosquitto/config/server.crt
                keyfile /mosquitto/config/server.key
                listener 8884
                allow_anonymous true
                certfile /mosquitto/config/wrong.crt
                keyfile /mosquitto/config/wrong.key
                listener 8885
                allow_anonymous true
                cafile /mosquitto/config/ca.pem
                certfile /mosquitto/config/server.crt
                keyfile /mosquitto/config/server.key
                require_certificate true
                """;
        broker = new GenericContainer<>(MosquittoBroker.IMAGE)
                .withExposedPorts(SERVER_PORT, WRONG_HOST_PORT, MUTUAL_PORT)
                .withCopyToContainer(Transferable.of(config), "/mosquitto/config/mosquitto.conf")
                .withCopyToContainer(Transferable.of(pki.certificatePem("server")), "/mosquitto/config/server.crt")
                .withCopyToContainer(Transferable.of(pki.privateKeyPem("server")), "/mosquitto/config/server.key")
                .withCopyToContainer(Transferable.of(pki.certificatePem("wrong")), "/mosquitto/config/wrong.crt")
                .withCopyToContainer(Transferable.of(pki.privateKeyPem("wrong")), "/mosquitto/config/wrong.key")
                .withCopyToContainer(
                        Transferable.of(Files.readAllBytes(Path.of(pki.caPem()))), "/mosquitto/config/ca.pem")
                .waitingFor(Wait.forLogMessage(".*mosquitto version .* running.*", 1));
        broker.start();
    }

    @AfterAll
    static void stopBroker() {
        if (broker != null) {
            broker.stop();
        }
    }

    private static BrokerConfig.Builder config(MqttVersion version, int port, BrokerConfig.Tls tls) {
        return BrokerConfig.builder("tls", broker.getHost())
                .port(broker.getMappedPort(port))
                .version(version)
                .tls(tls)
                .clientIdPrefix(MosquittoBroker.unique("tls"))
                .connectTimeout(Duration.ofSeconds(5))
                .publishTimeout(Duration.ofSeconds(5));
    }

    private static MqttBrokers brokers(BrokerConfig config) {
        return new MqttBrokers(Map.of(config.name(), config), null, DeliveryFailureHandler.logging());
    }

    private static void assertPublishes(BrokerConfig config) {
        String topic = MosquittoBroker.unique("tls");
        // QoS 1: the call returns only when the broker acknowledged the message over the TLS connection
        try (MqttBrokers brokers = brokers(config)) {
            brokers.get(null)
                    .publisher()
                    .publishNow(OutboundMessage.builder(topic).text("hello").build());
        }
    }

    @ParameterizedTest
    @EnumSource(MqttVersion.class)
    void aConfiguredCaCertificateIsTrusted(MqttVersion version) {
        assertPublishes(config(version, SERVER_PORT, BrokerConfig.Tls.withCaCertificate(pki.caPem()))
                .build());
    }

    @ParameterizedTest
    @EnumSource(MqttVersion.class)
    void aConfiguredTrustStoreIsTrusted(MqttVersion version) {
        assertPublishes(config(
                        version,
                        SERVER_PORT,
                        new BrokerConfig.Tls(true, null, pki.trustStore(), TestPki.PASSWORD, null, null, "PKCS12"))
                .build());
    }

    @Test
    void theJvmDefaultTrustStoreDoesNotTrustTheTestCa() {
        BrokerConfig config =
                config(MqttVersion.V5, SERVER_PORT, BrokerConfig.Tls.defaults()).build();
        try (MqttBrokers brokers = brokers(config)) {
            assertThatThrownBy(() -> brokers.get(null)
                            .publisher()
                            .publishNow(OutboundMessage.builder("t").build()))
                    .isInstanceOf(MqttDeliveryException.class)
                    .hasMessageContaining("cannot connect to MQTT broker")
                    .satisfies(e -> assertThat(rootCauses(e)).contains("PKIX path building failed"));
        }
    }

    @Test
    void aCertificateForAnotherHostNameIsRefusedEvenThoughItsCaIsTrusted() {
        BrokerConfig config = config(MqttVersion.V5, WRONG_HOST_PORT, BrokerConfig.Tls.withCaCertificate(pki.caPem()))
                .build();
        try (MqttBrokers brokers = brokers(config)) {
            assertThatThrownBy(() -> brokers.get(null)
                            .publisher()
                            .publishNow(OutboundMessage.builder("t").build()))
                    .isInstanceOf(MqttDeliveryException.class)
                    .satisfies(e ->
                            assertThat(rootCauses(e)).containsAnyOf("No subject alternative", "subject alternative"));
        }
    }

    @Test
    void aListenerThatDemandsAClientCertificateNeedsTheConfiguredKeyStore() {
        BrokerConfig without = config(MqttVersion.V5, MUTUAL_PORT, BrokerConfig.Tls.withCaCertificate(pki.caPem()))
                .build();
        try (MqttBrokers brokers = brokers(without)) {
            assertThatThrownBy(() -> brokers.get(null)
                            .publisher()
                            .publishNow(OutboundMessage.builder("t").build()))
                    .isInstanceOf(MqttDeliveryException.class);
        }

        BrokerConfig with = config(
                        MqttVersion.V5,
                        MUTUAL_PORT,
                        new BrokerConfig.Tls(
                                true, pki.caPem(), null, null, pki.file("client.p12"), TestPki.PASSWORD, "PKCS12"))
                .build();
        assertPublishes(with);
    }

    @Test
    void anUnreadableStoreFailsWhenTheBrokersAreCreatedAndNeverShowsAPassword() {
        BrokerConfig config = config(
                        MqttVersion.V5,
                        SERVER_PORT,
                        new BrokerConfig.Tls(
                                true, null, pki.file("does-not-exist.p12"), "tr0ub4dor-pw", null, null, "PKCS12"))
                .build();

        assertThatThrownBy(() -> brokers(config))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot set up TLS")
                .hasMessageContaining("does-not-exist.p12")
                .hasMessageNotContaining("tr0ub4dor-pw");

        BrokerConfig wrongPassword = config(
                        MqttVersion.V5,
                        SERVER_PORT,
                        new BrokerConfig.Tls(true, null, pki.trustStore(), "tr0ub4dor-pw", null, null, "PKCS12"))
                .build();
        assertThatThrownBy(() -> brokers(wrongPassword))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("cannot set up TLS")
                .hasMessageNotContaining("tr0ub4dor-pw");
    }

    /** The messages of an exception and all its causes. */
    private static String rootCauses(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t).append(" | ");
        }
        return text.toString();
    }
}
