/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.neo4j.Neo4jContainer;
import org.testcontainers.utility.MountableFile;

/**
 * TLS against a real Neo4j whose Bolt port requires TLS with a self-signed certificate for {@code localhost} (made by the
 * test with {@code keytool}). The certificate is also the CA file the connection trusts.
 */
class Neo4jTlsIT {

    static final String PASSWORD = AbstractNeo4jIT.PASSWORD;

    static Neo4jContainer neo4j;
    static Path ca;
    static int boltPort;

    @BeforeAll
    static void startTlsNeo4j(@TempDir Path dir) throws Exception {
        Path ssl = Files.createDirectory(dir.resolve("ssl"));
        Files.createDirectory(ssl.resolve("trusted"));
        Files.createDirectory(ssl.resolve("revoked"));
        Path keystore = dir.resolve("server.p12");
        run(
                "keytool",
                "-genkeypair",
                "-alias",
                "neo4j",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "2",
                "-dname",
                "CN=localhost",
                "-ext",
                "SAN=dns:localhost",
                "-keystore",
                keystore.toString(),
                "-storetype",
                "PKCS12",
                "-storepass",
                "changeit",
                "-keypass",
                "changeit");
        ca = ssl.resolve("public.crt");
        Files.writeString(
                ca,
                run(
                        "keytool",
                        "-exportcert",
                        "-rfc",
                        "-alias",
                        "neo4j",
                        "-keystore",
                        keystore.toString(),
                        "-storetype",
                        "PKCS12",
                        "-storepass",
                        "changeit"));
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var in = Files.newInputStream(keystore)) {
            store.load(in, "changeit".toCharArray());
        }
        PrivateKey key = (PrivateKey) store.getKey("neo4j", "changeit".toCharArray());
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                        .encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        Files.writeString(ssl.resolve("private.key"), pem);
        for (Path p : new Path[] {ssl, ssl.resolve("trusted"), ssl.resolve("revoked")}) {
            Files.setPosixFilePermissions(p, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        Files.setPosixFilePermissions(ca, PosixFilePermissions.fromString("rw-r--r--"));
        // the key stays private on the host; only the copy inside the container is readable by the neo4j user
        Path privateKey = ssl.resolve("private.key");
        Files.setPosixFilePermissions(privateKey, PosixFilePermissions.fromString("rw-------"));

        neo4j = AbstractNeo4jIT.newContainer()
                .withCopyFileToContainer(MountableFile.forHostPath(ssl), "/ssl")
                .withCopyFileToContainer(MountableFile.forHostPath(privateKey, 0644), "/ssl/private.key")
                .withEnv("NEO4J_server_bolt_tls__level", "REQUIRED")
                .withEnv("NEO4J_dbms_ssl_policy_bolt_enabled", "true")
                .withEnv("NEO4J_dbms_ssl_policy_bolt_base__directory", "/ssl")
                .withEnv("NEO4J_dbms_ssl_policy_bolt_private__key", "private.key")
                .withEnv("NEO4J_dbms_ssl_policy_bolt_public__certificate", "public.crt")
                .withEnv("NEO4J_dbms_ssl_policy_bolt_client__auth", "NONE");
        neo4j.start();
        boltPort = neo4j.getMappedPort(7687);
    }

    @AfterAll
    static void stop() {
        if (neo4j != null) {
            neo4j.stop();
        }
    }

    private static String run(String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException(command[0] + " failed: " + output);
        }
        return output;
    }

    private static Object ping(String uri, Consumer<Neo4jConnectionProperties> customizer) {
        Neo4jConnectionProperties p = new Neo4jConnectionProperties();
        p.setUri(uri);
        p.setUsername("neo4j");
        p.setPassword(PASSWORD);
        p.setAllowPlaintext(false);
        customizer.accept(p);
        try (Neo4jDriverRegistry registry = new Neo4jDriverRegistry(Map.of("default", p), Map.of())) {
            return new Neo4jOperations(registry)
                    .execute(Neo4jOperation.VALUE, Map.of("query", "RETURN 42"), Map.of())
                    .get(Neo4jParameters.VALUE);
        }
    }

    @Test
    void aCaFileTrustsTheServerCertificate() {
        assertThat(ping("bolt://localhost:" + boltPort, p -> p.setTlsCaFile(ca.toString())))
                .isEqualTo(42L);
    }

    @Test
    void theSelfSignedCertificateIsRefusedWithoutTheCaFile() {
        assertThatThrownBy(() -> ping("bolt://localhost:" + boltPort, p -> p.setTls(true)))
                .isInstanceOf(Neo4jConnectorException.class)
                .hasMessageContaining("neo4j-value");
        assertThatThrownBy(() -> ping("bolt+s://localhost:" + boltPort, p -> {}))
                .isInstanceOf(Neo4jConnectorException.class);
    }

    @Test
    void theSscSchemeAcceptsAnyCertificate() {
        assertThat(ping("bolt+ssc://localhost:" + boltPort, p -> {})).isEqualTo(42L);
    }

    @Test
    void theHostNameOfTheCertificateIsChecked() {
        // the certificate is for "localhost" only
        assertThatThrownBy(() -> ping("bolt://127.0.0.1:" + boltPort, p -> p.setTlsCaFile(ca.toString())))
                .isInstanceOf(Neo4jConnectorException.class);
        assertThat(ping("bolt://127.0.0.1:" + boltPort, p -> {
                    p.setTlsCaFile(ca.toString());
                    p.setTlsAllowInvalidHostnames(true);
                }))
                .isEqualTo(42L);
    }

    @Test
    void aPlaintextClientCannotTalkToATlsOnlyServer() {
        assertThatThrownBy(() -> ping("bolt://localhost:" + boltPort, p -> {}))
                .isInstanceOf(Neo4jConnectorException.class);
    }
}
