/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ClientTls;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClient;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.client.ExternalTaskClientException;
import io.grpc.Status;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** The real Netty server on a random port: plaintext, TLS with a CA or a trust store, mutual TLS. */
class NettyTransportTest {

    static final String TLS = "src/test/resources/tls/";
    static final String PASSWORD = "changeit";

    private static String file(String name) {
        return Path.of(TLS + name).toAbsolutePath().toString();
    }

    private static Consumer<GrpcExternalTasksPlugin> netty(Consumer<GrpcExternalTasksPlugin> more) {
        return p -> {
            p.setAutoStart(true);
            more.accept(p);
        };
    }

    private static Consumer<GrpcExternalTasksPlugin> tls(String clientAuth, Consumer<GrpcExternalTasksPlugin> more) {
        return netty(p -> {
            p.setTlsKeyStore(file("server.p12"));
            p.setTlsKeyStorePassword(PASSWORD);
            if (!clientAuth.equals("none")) {
                p.setTlsCaCertificate(file("ca.pem"));
                p.setTlsClientAuth(clientAuth);
            }
            more.accept(p);
        });
    }

    private static ExternalTaskClient.Builder client(TestEngine env) {
        return ExternalTaskClient.builder()
                .target("127.0.0.1:" + env.plugin.getPort())
                .workerId("w1");
    }

    /** What the server answered to an unlock of a task that does not exist: NOT_FOUND means "reached the engine". */
    private static Status.Code probe(ExternalTaskClient client) {
        try (client) {
            client.unlock("no-such-task");
            throw new AssertionError("the unlock succeeded");
        } catch (ExternalTaskClientException e) {
            return e.code();
        }
    }

    @Test
    void plaintextOnLoopbackWithABearerToken() {
        try (TestEngine env = TestEngine.start(netty(p -> {}))) {
            assertThat(env.plugin.getPort()).isPositive();
            assertThat(probe(client(env)
                            .plaintext()
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.NOT_FOUND);
            assertThat(probe(client(env).plaintext().build())).isEqualTo(Status.Code.UNAUTHENTICATED);
            assertThat(probe(client(env)
                            .plaintext()
                            .bearerToken("wrong-token-0123456789")
                            .build()))
                    .isEqualTo(Status.Code.UNAUTHENTICATED);
        }
    }

    @Test
    void tlsWithTheCaCertificateOrATrustStoreOfTheClient() {
        try (TestEngine env = TestEngine.start(tls("none", p -> {}))) {
            assertThat(probe(client(env)
                            .tls(ClientTls.caCertificate(file("ca.pem")))
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.NOT_FOUND);
            assertThat(probe(client(env)
                            .tls(new ClientTls(null, file("trust.p12"), PASSWORD, null, null, null))
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.NOT_FOUND);
        }
    }

    @Test
    void aClientThatDoesNotTrustTheServerCertificateOrSpeaksPlaintextCannotConnect() {
        try (TestEngine env = TestEngine.start(tls("none", p -> {}))) {
            assertThat(probe(client(env)
                            .tls(ClientTls.caCertificate(file("other-ca.pem")))
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.UNAVAILABLE);
            assertThat(probe(client(env)
                            .tls(ClientTls.jvmTrust())
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.UNAVAILABLE);
            assertThat(probe(client(env)
                            .plaintext()
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.UNAVAILABLE);
        }
    }

    @Test
    void mutualTlsRequiresAClientCertificateOfTheTrustedCa() {
        try (TestEngine env = TestEngine.start(tls("require", p -> {}))) {
            ClientTls ca = ClientTls.caCertificate(file("ca.pem"));
            assertThat(probe(client(env)
                            .tls(ca)
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .as("no client certificate")
                    .isEqualTo(Status.Code.UNAVAILABLE);
            assertThat(probe(client(env)
                            .tls(ca.withClientCertificate(file("rogue.p12"), PASSWORD))
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .as("a certificate of another CA")
                    .isEqualTo(Status.Code.UNAVAILABLE);
            assertThat(probe(client(env)
                            .tls(ca.withClientCertificate(file("alice.p12"), PASSWORD))
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.NOT_FOUND);
        }
    }

    @Test
    void theClientCertificateAuthenticatesTheUserNamedByItsCommonName() throws Exception {
        try (TestEngine env = TestEngine.start(tls("optional", p -> p.setClientCertificateAuthentication(true)))) {
            var identity = env.engine.getIdentityService();
            identity.saveUser(identity.newUser("alice"));
            identity.createMembership("alice", "workers");
            ClientTls ca = ClientTls.caCertificate(file("ca.pem"));
            ExternalTaskClient alice = client(env)
                    .tls(ca.withClientCertificate(file("alice.p12"), PASSWORD))
                    .build();
            ExternalTaskClient anonymous = client(env).tls(ca).build();

            assertThat(probe(alice)).as("the certificate is the credential").isEqualTo(Status.Code.NOT_FOUND);
            assertThat(probe(anonymous)).as("no certificate, no token").isEqualTo(Status.Code.UNAUTHENTICATED);
            assertThat(probe(client(env)
                            .tls(ca)
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .as("OPTIONAL: a token works without a certificate")
                    .isEqualTo(Status.Code.NOT_FOUND);
        }
    }

    @Test
    void theEngineAuthorizationAppliesToTheUserOfTheCertificate() throws Exception {
        try (TestEngine env = TestEngine.start(tls("require", p -> p.setClientCertificateAuthentication(true)))) {
            // alice is an engine user without any permission: the certificate authenticates her, the engine refuses
            var identity = env.engine.getIdentityService();
            identity.saveUser(identity.newUser("alice"));
            env.startOrder(java.util.Map.of());
            try (ExternalTaskClient alice = client(env)
                    .tls(ClientTls.caCertificate(file("ca.pem")).withClientCertificate(file("alice.p12"), PASSWORD))
                    .build()) {
                var tasks = new java.util.concurrent.LinkedBlockingQueue<Object>();
                alice.subscribe("charge", java.time.Duration.ofSeconds(30), (task, context) -> {
                    tasks.add(task);
                    return io.github.kthoms.operaton.plugin.grpcexternaltasks.client.TaskResult.complete();
                });
                assertThat(tasks.poll(1500, java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isNull();
            }
            identity.createMembership("alice", "workers");
            try (ExternalTaskClient alice = client(env)
                    .tls(ClientTls.caCertificate(file("ca.pem")).withClientCertificate(file("alice.p12"), PASSWORD))
                    .build()) {
                var tasks = new java.util.concurrent.LinkedBlockingQueue<Object>();
                alice.subscribe("charge", java.time.Duration.ofSeconds(30), (task, context) -> {
                    tasks.add(task);
                    return io.github.kthoms.operaton.plugin.grpcexternaltasks.client.TaskResult.complete();
                });
                assertThat(tasks.poll(5, java.util.concurrent.TimeUnit.SECONDS)).isNotNull();
            }
        }
    }

    @Test
    void theEngineClosingStopsTheServer() {
        int port;
        try (TestEngine env = TestEngine.start(netty(p -> {}))) {
            port = env.plugin.getPort();
            assertThat(probe(client(env)
                            .plaintext()
                            .bearerToken(TestEngine.WORKER_TOKEN)
                            .build()))
                    .isEqualTo(Status.Code.NOT_FOUND);
        }
        try (ExternalTaskClient late = ExternalTaskClient.builder()
                .target("127.0.0.1:" + port)
                .plaintext()
                .bearerToken(TestEngine.WORKER_TOKEN)
                .callTimeout(java.time.Duration.ofSeconds(3))
                .build()) {
            assertThatThrownBy(() -> late.unlock("x"))
                    .isInstanceOfSatisfying(
                            ExternalTaskClientException.class,
                            e -> assertThat(e.code()).isEqualTo(Status.Code.UNAVAILABLE));
        }
    }

    @Test
    void unusableTlsMaterialFailsTheEngineStartWithTheFileAndTheProperty() {
        assertThatThrownBy(() -> TestEngine.start(netty(p -> {
                    p.setTlsKeyStore(file("missing.p12"));
                    p.setTlsKeyStorePassword(PASSWORD);
                })))
                .hasMessageContaining("tls.keyStore")
                .hasMessageContaining("missing.p12");
        assertThatThrownBy(() -> TestEngine.start(netty(p -> {
                    p.setTlsKeyStore(file("server.p12"));
                    p.setTlsKeyStorePassword("wrong-password");
                })))
                .hasMessageContaining("tls.keyStore");
        assertThatThrownBy(() -> TestEngine.start(netty(p -> {
                    p.setTlsKeyStore(file("server.p12"));
                    p.setTlsKeyStorePassword(PASSWORD);
                    p.setTlsClientAuth("require");
                    p.setTlsCaCertificate(file("server.p12")); // not PEM
                })))
                .hasMessageContaining("tls.caCertificate");
    }

    @Test
    void aPortThatIsInUseFailsTheEngineStartNamingTheAddress() throws Exception {
        try (ServerSocket taken = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            assertThatThrownBy(() -> TestEngine.start(netty(p -> p.setPort(taken.getLocalPort()))))
                    .hasMessageContaining("cannot listen on 127.0.0.1:" + taken.getLocalPort());
        }
    }

    @Test
    void aFailedAuthenticationIsLoggedAtWarnWithThePeerAddressOncePerMinuteAndNeverWithTheCredential() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                "io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.AuthInterceptor");
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
                new ch.qos.logback.core.read.ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try (TestEngine env = TestEngine.start(netty(p -> {}))) {
            String secret = "wrong-token-SECRET-0123456789";
            for (int i = 0; i < 3; i++) {
                assertThat(probe(client(env).plaintext().bearerToken(secret).build()))
                        .isEqualTo(Status.Code.UNAUTHENTICATED);
            }

            assertThat(logs.list).hasSize(1);
            var event = logs.list.get(0);
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("127.0.0.1")
                    .contains("ExternalTaskService/Unlock")
                    .doesNotContain("SECRET");
        } finally {
            logger.detachAppender(logs);
        }
    }

    @Test
    void aCallWithoutAnyCredentialIsLoggedAtWarnOnceAsWell() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                "io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.AuthInterceptor");
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs =
                new ch.qos.logback.core.read.ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try (TestEngine env = TestEngine.start(netty(p -> {}))) {
            for (int i = 0; i < 3; i++) {
                assertThat(probe(client(env).plaintext().build())).isEqualTo(Status.Code.UNAUTHENTICATED);
            }

            assertThat(logs.list).hasSize(1);
            assertThat(logs.list.get(0).getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(logs.list.get(0).getFormattedMessage()).contains("127.0.0.1");
        } finally {
            logger.detachAppender(logs);
        }
    }
}
