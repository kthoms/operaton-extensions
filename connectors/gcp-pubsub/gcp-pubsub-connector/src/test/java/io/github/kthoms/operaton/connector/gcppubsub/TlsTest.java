/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.pubsub.v1.PublishRequest;
import com.google.pubsub.v1.PublishResponse;
import com.google.pubsub.v1.PublisherGrpc;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.ClientAuth;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContextBuilder;
import io.grpc.stub.StreamObserver;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Custom TLS: a Pub/Sub endpoint (a gRPC server speaking the Publisher service) with a self-signed certificate that
 * requires a client certificate. The connection trusts it through its trust store and authenticates with its key store.
 */
class TlsTest {

    static final String PASSWORD = "changeit";
    static Server server;
    static Path trustStore;
    static Path keyStore;

    @BeforeAll
    static void startServer(@TempDir Path dir) throws Exception {
        keyStore = dir.resolve("key.p12");
        run(
                "keytool",
                "-genkeypair",
                "-alias",
                "pubsub",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-dname",
                "CN=localhost",
                "-ext",
                "san=dns:localhost,ip:127.0.0.1",
                "-validity",
                "2",
                "-storetype",
                "PKCS12",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD);
        Path cert = dir.resolve("cert.pem");
        run(
                "keytool",
                "-exportcert",
                "-alias",
                "pubsub",
                "-rfc",
                "-keystore",
                keyStore.toString(),
                "-storepass",
                PASSWORD,
                "-file",
                cert.toString());
        trustStore = dir.resolve("trust.p12");
        run(
                "keytool",
                "-importcert",
                "-noprompt",
                "-alias",
                "pubsub",
                "-file",
                cert.toString(),
                "-storetype",
                "PKCS12",
                "-keystore",
                trustStore.toString(),
                "-storepass",
                PASSWORD);

        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(load(keyStore), PASSWORD.toCharArray());
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(load(trustStore));
        server = NettyServerBuilder.forPort(0)
                .sslContext(GrpcSslContexts.configure(SslContextBuilder.forServer(keys))
                        .trustManager(trust)
                        .clientAuth(ClientAuth.REQUIRE)
                        .build())
                .addService(new PublisherGrpc.PublisherImplBase() {
                    @Override
                    public void publish(PublishRequest request, StreamObserver<PublishResponse> response) {
                        response.onNext(PublishResponse.newBuilder()
                                .addMessageIds("tls-1")
                                .build());
                        response.onCompleted();
                    }
                })
                .build()
                .start();
    }

    @AfterAll
    static void stopServer() throws Exception {
        server.shutdownNow().awaitTermination(10, TimeUnit.SECONDS);
    }

    private static KeyStore load(Path path) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(path)) {
            store.load(in, PASSWORD.toCharArray());
        }
        return store;
    }

    private static void run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        if (process.waitFor() != 0) {
            throw new IllegalStateException("command failed: " + command[0] + " " + command[1] + "\n" + output);
        }
    }

    private static GcpConnectionConfig config() {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:" + server.getPort());
        config.setProjectId("p");
        return config;
    }

    private static String publish(GcpConnectionConfig config) {
        try (GcpConnectionRegistry registry =
                new GcpConnectionRegistry(Map.of("tls", config), null, DeliveryFailureHandler.logging())) {
            GcpConnection connection = registry.connection("tls");
            return registry.sender()
                    .sendNow(connection, new OutboundMessage("projects/p/topics/t", "x", Map.of(), null))
                    .messageId();
        }
    }

    @Test
    void trustStoreAndKeyStoreOpenAMutualTlsConnection() {
        GcpConnectionConfig config = config();
        config.setTrustStore(trustStore.toString());
        config.setTrustStorePassword(PASSWORD);
        config.setKeyStore(keyStore.toString());
        config.setKeyStorePassword(PASSWORD);

        assertThat(publish(config)).isEqualTo("tls-1");
    }

    @Test
    void withoutTheClientCertificateTheHandshakeFails() {
        GcpConnectionConfig config = config();
        config.setTrustStore(trustStore.toString());
        config.setTrustStorePassword(PASSWORD);
        config.setPublishTimeout(Duration.ofSeconds(10));

        assertThatThrownBy(() -> publish(config)).isInstanceOf(GcpDeliveryException.class);
    }

    @Test
    void anUnreadableStoreFailsLoudlyWithoutNamingItsContent() throws Exception {
        Path broken = Files.createTempFile("broken", ".p12");
        Files.writeString(broken, "TOPSECRETSTORECONTENT");
        try {
            GcpConnectionConfig config = config();
            config.setTrustStore(broken.toString());
            config.setTrustStorePassword(PASSWORD);

            assertThatThrownBy(() -> publish(config))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("TLS")
                    .hasMessageNotContaining("TOPSECRETSTORECONTENT");
        } finally {
            Files.deleteIfExists(broken);
        }
    }

    @Test
    void storeSettingsAreValidatedAtStartup() {
        GcpConnectionConfig missing = config();
        missing.setKeyStore("/does/not/exist.p12");
        assertThatThrownBy(
                        () -> new GcpConnectionRegistry(Map.of("t", missing), null, DeliveryFailureHandler.logging()))
                .hasMessageContaining("key-store");
        GcpConnectionConfig orphan = config();
        orphan.setTrustStorePassword("x");
        assertThatThrownBy(() -> new GcpConnectionRegistry(Map.of("t", orphan), null, DeliveryFailureHandler.logging()))
                .hasMessageContaining("trust-store-password requires trust-store");
        assertThat(List.of(config().toString()))
                .allSatisfy(text -> assertThat(text).contains("jvm-default"));
    }
}
