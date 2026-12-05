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

import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsConnectionException;
import io.github.kthoms.operaton.connector.nats.server.NatsServer;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** TLS against a real NATS server: a CA file, a trust store and a client key store; never only the JVM default. */
class TlsTest {

    private static final String PASSWORD = "changeit";

    @TempDir
    Path temp;

    private static String resource(String name) throws Exception {
        return new File(TlsTest.class.getResource("/tls/" + name).toURI()).getAbsolutePath();
    }

    private static GenericContainer<?> tlsServer(String crt, String key, boolean verifyClients) {
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(NatsTestServer.IMAGE))
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/" + crt, 0644), "/tls/server.crt")
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/" + key, 0644), "/tls/server.key")
                .withExposedPorts(4222)
                .waitingFor(Wait.forLogMessage(".*Server is ready.*", 1));
        if (verifyClients) {
            container.withCommand(
                    "--tlsverify",
                    "--tlscert",
                    "/tls/server.crt",
                    "--tlskey",
                    "/tls/server.key",
                    "--tlscacert",
                    "/tls/server.crt");
        } else {
            container.withCommand("--tls", "--tlscert", "/tls/server.crt", "--tlskey", "/tls/server.key");
        }
        return container;
    }

    private static NatsServer server(GenericContainer<?> container, ServerConfig.Builder builder) {
        return new NatsServer(
                builder.url("tls://" + container.getHost() + ":" + container.getMappedPort(4222))
                        .connectionTimeout(Duration.ofSeconds(5))
                        .build(),
                DeliveryFailureHandler.logging());
    }

    private void publishWorks(NatsServer server) {
        assertThat(server.publisher()
                        .sendNow(OutboundMessage.builder("tls.check").text("x").build())
                        .jetStream())
                .isFalse();
    }

    private Path trustStoreOf(String crt) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        try (InputStream in = Files.newInputStream(Path.of(resource(crt)))) {
            store.setCertificateEntry(
                    "ca", CertificateFactory.getInstance("X.509").generateCertificate(in));
        }
        Path file = temp.resolve("trust.p12");
        try (OutputStream out = Files.newOutputStream(file)) {
            store.store(out, PASSWORD.toCharArray());
        }
        return file;
    }

    private Path clientKeyStore() throws Exception {
        String pem = Files.readString(Path.of(resource("server.key")))
                .replaceAll("-----[A-Z ]+-----", "")
                .replaceAll("\\s", "");
        PrivateKey key = KeyFactory.getInstance("RSA")
                .generatePrivate(
                        new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem.getBytes(StandardCharsets.US_ASCII))));
        Certificate certificate;
        try (InputStream in = Files.newInputStream(Path.of(resource("server.crt")))) {
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry("client", key, PASSWORD.toCharArray(), new Certificate[] {certificate});
        Path file = temp.resolve("client.p12");
        try (OutputStream out = Files.newOutputStream(file)) {
            store.store(out, PASSWORD.toCharArray());
        }
        return file;
    }

    @Test
    void theConfiguredCaIsTrustedAndTheJvmDefaultIsNot() throws Exception {
        try (GenericContainer<?> container = tlsServer("server.crt", "server.key", false)) {
            container.start();
            try (NatsServer trusted =
                    server(container, ServerConfig.builder("tls").caCertificate(resource("server.crt")))) {
                publishWorks(trusted);
            }
            try (NatsServer untrusted = server(container, ServerConfig.builder("tls"))) {
                assertThatThrownBy(untrusted::connection).isInstanceOf(NatsConnectionException.class);
            }
        }
    }

    @Test
    void aTrustStoreFileIsUsed() throws Exception {
        try (GenericContainer<?> container = tlsServer("server.crt", "server.key", false)) {
            container.start();
            Path trust = trustStoreOf("server.crt");
            try (NatsServer server =
                    server(container, ServerConfig.builder("tls").trustStore(trust.toString(), PASSWORD))) {
                publishWorks(server);
            }
            try (NatsServer wrongPassword = new NatsServer(
                    ServerConfig.builder("tls")
                            .url("tls://localhost:1")
                            .trustStore(trust.toString(), "wrong")
                            .build(),
                    DeliveryFailureHandler.logging())) {
                throw new AssertionError("a wrong trust store password must fail when the config is built");
            } catch (IllegalArgumentException expected) {
                assertThat(expected.getMessage())
                        .contains("TLS settings cannot be loaded")
                        .doesNotContain("wrong");
            }
        }
    }

    @Test
    void aServerCertificateForAnotherHostNameIsRefused() throws Exception {
        try (GenericContainer<?> container = tlsServer("other-name.crt", "other-name.key", false)) {
            container.start();
            try (NatsServer server =
                    server(container, ServerConfig.builder("tls").caCertificate(resource("other-name.crt")))) {
                assertThatThrownBy(server::connection).isInstanceOf(NatsConnectionException.class);
            }
        }
    }

    @Test
    void mutualTlsNeedsTheClientKeyStore() throws Exception {
        try (GenericContainer<?> container = tlsServer("server.crt", "server.key", true)) {
            container.start();
            try (NatsServer withoutCertificate =
                    server(container, ServerConfig.builder("tls").caCertificate(resource("server.crt")))) {
                assertThatThrownBy(withoutCertificate::connection).isInstanceOf(NatsConnectionException.class);
            }
            Path keys = clientKeyStore();
            try (NatsServer mutual = server(
                    container,
                    ServerConfig.builder("tls")
                            .caCertificate(resource("server.crt"))
                            .keyStore(keys.toString(), PASSWORD))) {
                publishWorks(mutual);
            }
        }
    }

    @Test
    void unreadableOrContradictoryTlsSettingsFailWhenTheConfigIsBuilt() throws Exception {
        assertThatThrownBy(() -> ServerConfig.builder("tls")
                        .url("tls://h")
                        .caCertificate("/no/such/ca.pem")
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("TLS settings cannot be loaded");
        assertThatThrownBy(() -> ServerConfig.builder("tls")
                        .url("tls://h")
                        .caCertificate(resource("server.crt"))
                        .trustStore("x.p12", "p")
                        .build())
                .hasMessageContaining("either trustStore or caCertificate");
    }
}
