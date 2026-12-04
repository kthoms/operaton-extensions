/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnection;
import io.github.kthoms.operaton.connector.redis.connection.RedisConnectionConfig;
import io.github.kthoms.operaton.connector.redis.connection.RedisOperationException;
import io.github.kthoms.operaton.connector.redis.delivery.DeliveryFailureHandler;
import java.io.File;
import java.net.URISyntaxException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

/** Authentication and TLS against throw-away servers. */
class ConnectionSecurityTest {

    private static RedisConnection connect(RedisConnectionConfig config) {
        return new RedisConnection(config, DeliveryFailureHandler.logging());
    }

    @Test
    void passwordIsRequiredAndNeverAppearsInErrors() {
        try (GenericContainer<?> redis = new GenericContainer<>(RedisServer.IMAGE)
                .withExposedPorts(6379)
                .withCommand("redis-server", "--requirepass", "s3cret-pw")
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1))) {
            redis.start();
            RedisConnectionConfig.Builder base = RedisConnectionConfig.builder("secured")
                    .host(redis.getHost())
                    .port(redis.getMappedPort(6379));

            try (RedisConnection good = connect(base.password("s3cret-pw").build())) {
                assertThat(good.<String>execute(c -> c.ping())).isEqualTo("PONG");
            }
            try (RedisConnection none = connect(RedisConnectionConfig.builder("secured")
                    .host(redis.getHost())
                    .port(redis.getMappedPort(6379))
                    .build())) {
                assertThatThrownBy(() -> none.execute(c -> c.ping())).isInstanceOf(RedisOperationException.class);
            }
            try (RedisConnection wrong = connect(RedisConnectionConfig.builder("secured")
                    .host(redis.getHost())
                    .port(redis.getMappedPort(6379))
                    .password("not-the-password")
                    .build())) {
                assertThatThrownBy(() -> wrong.execute(c -> c.ping()))
                        .isInstanceOf(RedisOperationException.class)
                        .satisfies(e -> {
                            assertThat(e.getMessage())
                                    .doesNotContain("not-the-password")
                                    .doesNotContain("s3cret-pw");
                        });
            }
        }
    }

    @Test
    void aclUserCanConnectWithItsPassword() {
        try (GenericContainer<?> redis = new GenericContainer<>(RedisServer.IMAGE)
                .withExposedPorts(6379)
                .withCommand(
                        "sh",
                        "-c",
                        "echo 'user alice on >alice-pw ~* +@all' > /tmp/users.acl && redis-server --aclfile /tmp/users.acl")
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1))) {
            redis.start();

            try (RedisConnection alice = connect(RedisConnectionConfig.builder("acl")
                    .host(redis.getHost())
                    .port(redis.getMappedPort(6379))
                    .username("alice")
                    .password("alice-pw")
                    .build())) {
                assertThat(alice.<String>execute(c -> c.aclWhoami())).isEqualTo("alice");
            }
        }
    }

    private static File resource(String name) throws URISyntaxException {
        return new File(ConnectionSecurityTest.class.getResource("/tls/" + name).toURI());
    }

    @Test
    void tlsVerifiesTheServerCertificateAgainstTheConfiguredCa() throws Exception {
        try (GenericContainer<?> redis = new GenericContainer<>(RedisServer.IMAGE)
                .withExposedPorts(6379)
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/server.crt", 0644), "/tls/server.crt")
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/server.key", 0644), "/tls/server.key")
                .withCommand(
                        "redis-server",
                        "--port",
                        "0",
                        "--tls-port",
                        "6379",
                        "--tls-cert-file",
                        "/tls/server.crt",
                        "--tls-key-file",
                        "/tls/server.key",
                        "--tls-ca-cert-file",
                        "/tls/server.crt",
                        "--tls-auth-clients",
                        "no")
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1))) {
            redis.start();
            String host = redis.getHost();
            int port = redis.getMappedPort(6379);
            String ca = resource("server.crt").getAbsolutePath();

            RedisConnectionConfig trusted = RedisConnectionConfig.builder("tls")
                    .host(host)
                    .port(port)
                    .connectTimeout(Duration.ofSeconds(5))
                    .tls(new RedisConnectionConfig.Tls(true, true, ca, null, null, null, null, "PKCS12"))
                    .build();
            try (RedisConnection connection = connect(trusted)) {
                assertThat(connection.<String>execute(c -> c.ping())).isEqualTo("PONG");
                assertThat(trusted.describe()).contains("TLS");
            }

            // without the CA the self-signed certificate must be refused
            RedisConnectionConfig untrusted = RedisConnectionConfig.builder("tls")
                    .host(host)
                    .port(port)
                    .connectTimeout(Duration.ofSeconds(5))
                    .tls(Tls_defaults())
                    .build();
            try (RedisConnection connection = connect(untrusted)) {
                assertThatThrownBy(() -> connection.execute(c -> c.ping()))
                        .isInstanceOf(RedisOperationException.class)
                        .satisfies(ConnectionSecurityTest::assertCertificateRefused);
            }

            // a plain connection to the TLS port fails too
            try (RedisConnection plain = connect(RedisConnectionConfig.builder("plain")
                    .host(host)
                    .port(port)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build())) {
                assertThatThrownBy(() -> plain.execute(c -> c.ping())).isInstanceOf(RedisOperationException.class);
            }
        }
    }

    /** The failure must be the certificate check, not any connect failure. */
    private static void assertCertificateRefused(Throwable failure) {
        java.util.List<Throwable> chain = new java.util.ArrayList<>();
        for (Throwable t = failure; t != null && !chain.contains(t); t = t.getCause()) {
            chain.add(t);
        }
        assertThat(chain)
                .as("cause chain of %s", failure)
                .anyMatch(t -> t instanceof javax.net.ssl.SSLHandshakeException
                        || t instanceof java.security.cert.CertificateException
                        || t instanceof java.security.cert.CertPathBuilderException);
    }

    @Test
    void tlsRefusesACertificateWhoseNamesDoNotMatchTheHostUnlessVerifyHostnameIsOff() throws Exception {
        // other-name.crt names only redis.invalid; the client connects to the container's host (localhost)
        try (GenericContainer<?> redis = new GenericContainer<>(RedisServer.IMAGE)
                .withExposedPorts(6379)
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/other-name.crt", 0644), "/tls/s.crt")
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/other-name.key", 0644), "/tls/s.key")
                .withCommand(
                        "redis-server",
                        "--port",
                        "0",
                        "--tls-port",
                        "6379",
                        "--tls-cert-file",
                        "/tls/s.crt",
                        "--tls-key-file",
                        "/tls/s.key",
                        "--tls-ca-cert-file",
                        "/tls/s.crt",
                        "--tls-auth-clients",
                        "no")
                .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*\\n", 1))) {
            redis.start();
            String ca = resource("other-name.crt").getAbsolutePath();
            RedisConnectionConfig strict = RedisConnectionConfig.builder("tls")
                    .host(redis.getHost())
                    .port(redis.getMappedPort(6379))
                    .connectTimeout(Duration.ofSeconds(5))
                    .tls(new RedisConnectionConfig.Tls(true, true, ca, null, null, null, null, "PKCS12"))
                    .build();
            try (RedisConnection connection = connect(strict)) {
                assertThatThrownBy(() -> connection.execute(c -> c.ping()))
                        .isInstanceOf(RedisOperationException.class)
                        .satisfies(ConnectionSecurityTest::assertCertificateRefused);
            }

            RedisConnectionConfig lenient = RedisConnectionConfig.builder("tls")
                    .host(redis.getHost())
                    .port(redis.getMappedPort(6379))
                    .connectTimeout(Duration.ofSeconds(5))
                    .tls(new RedisConnectionConfig.Tls(true, false, ca, null, null, null, null, "PKCS12"))
                    .build();
            try (RedisConnection connection = connect(lenient)) {
                assertThat(connection.<String>execute(c -> c.ping())).isEqualTo("PONG");
            }
        }
    }

    @Test
    void aMissingCaFileIsReportedWithItsPath() {
        RedisConnectionConfig config = RedisConnectionConfig.builder("tls")
                .tls(new RedisConnectionConfig.Tls(true, true, "/no/such/ca.pem", null, null, null, null, "PKCS12"))
                .build();
        try (RedisConnection connection = connect(config)) {
            assertThatThrownBy(() -> connection.execute(c -> c.ping()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("/no/such/ca.pem");
        }
    }

    private static RedisConnectionConfig.Tls Tls_defaults() {
        return RedisConnectionConfig.Tls.defaults();
    }
}
