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
package io.github.kthoms.operaton.connector.mongodb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** TLS against a mongod that requires it, with a self-signed certificate generated for the test. */
class MongoTlsIT {

    @TempDir
    static Path dir;

    /** A mongod that requires TLS, with its self-signed certificate (which is also the CA file for clients). */
    record Server(GenericContainer<?> container, Path caFile, int port) {}

    static Server matching;
    static Server otherName;

    @BeforeAll
    static void startTlsServers() throws Exception {
        matching = startServer("localhost");
        otherName = startServer("mongo.test");
    }

    private static Server startServer(String name) throws Exception {
        Path keystore = dir.resolve(name + ".p12");
        run(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair",
                "-alias",
                "server",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "2",
                "-dname",
                "CN=" + name,
                "-ext",
                "SAN=dns:" + name,
                "-keystore",
                keystore.toString(),
                "-storetype",
                "PKCS12",
                "-storepass",
                "changeit",
                "-keypass",
                "changeit");
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            store.load(in, "changeit".toCharArray());
        }
        PrivateKey key = (PrivateKey) store.getKey("server", "changeit".toCharArray());
        String certPem = pem("CERTIFICATE", store.getCertificate("server").getEncoded());
        Path serverPem = dir.resolve(name + ".pem");
        Files.writeString(serverPem, pem("PRIVATE KEY", key.getEncoded()) + certPem);
        Path caFile = dir.resolve(name + "-ca.pem");
        Files.writeString(caFile, certPem);

        GenericContainer<?> container = new GenericContainer<>("mongo:8")
                .withExposedPorts(27017)
                .withCopyFileToContainer(MountableFile.forHostPath(serverPem), "/certs/server.pem")
                .withCommand(
                        "mongod",
                        "--tlsMode",
                        "requireTLS",
                        "--tlsCertificateKeyFile",
                        "/certs/server.pem",
                        "--tlsCAFile",
                        "/certs/server.pem",
                        "--tlsAllowConnectionsWithoutCertificates")
                .waitingFor(Wait.forLogMessage(".*[Ww]aiting for connections.*", 1));
        container.start();
        return new Server(container, caFile, container.getMappedPort(27017));
    }

    @AfterAll
    static void stop() {
        matching.container().stop();
        otherName.container().stop();
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(der)
                + "\n-----END " + type + "-----\n";
    }

    private static void run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException("command failed: " + output);
        }
    }

    private MongoConnectionProperties properties(Server server) {
        MongoConnectionProperties p = new MongoConnectionProperties();
        p.setUri("mongodb://localhost:" + server.port() + "/?directConnection=true");
        p.setDatabase("tlsdb");
        p.setServerSelectionTimeout(Duration.ofSeconds(3));
        return p;
    }

    private long count(MongoConnectionProperties properties) {
        try (MongoClientRegistry registry = new MongoClientRegistry(Map.of("default", properties), Map.of())) {
            return (Long) new MongoOperations(registry)
                    .execute(MongoOperation.COUNT, Map.of("collection", "c"), MongoParameters.resolver(Map.of()))
                    .get("count");
        }
    }

    @Test
    void connectsWhenTheServerCertificateIsSignedByTheConfiguredCa() {
        MongoConnectionProperties p = properties(matching);
        p.setTls(true);
        p.setTlsCaFile(matching.caFile().toString());

        assertThat(count(p)).isZero();
    }

    @Test
    void refusesAServerCertificateThatTheTrustStoreDoesNotKnow() {
        MongoConnectionProperties p = properties(matching);
        p.setTls(true);

        assertThatThrownBy(() -> count(p)).isInstanceOf(MongoConnectorException.class);
    }

    @Test
    void refusesAPlainConnectionToATlsServer() {
        MongoConnectionProperties p = properties(matching);
        p.setTls(false);

        assertThatThrownBy(() -> count(p)).isInstanceOf(MongoConnectorException.class);
    }

    @Test
    void checksTheHostNameUnlessToldNotTo() {
        MongoConnectionProperties p = properties(otherName);
        p.setTls(true);
        p.setTlsCaFile(otherName.caFile().toString());

        assertThatThrownBy(() -> count(p)).isInstanceOf(MongoConnectorException.class);

        p.setTlsAllowInvalidHostnames(true);
        assertThat(count(p)).isZero();
    }
}
