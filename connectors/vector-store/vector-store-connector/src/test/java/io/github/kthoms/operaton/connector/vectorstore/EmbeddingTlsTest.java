/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static io.github.kthoms.operaton.connector.vectorstore.Support.ingest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.function.Consumer;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The HTTPS connection to the embedding endpoint verifies the server against a configured CA or trust
 * store (never only the JVM default) and presents a configured client certificate.
 */
class EmbeddingTlsTest {

    static FakeEmbeddingsServer https;
    static FakeEmbeddingsServer mutual;

    @BeforeAll
    static void start() throws Exception {
        https = new FakeEmbeddingsServer(serverContext(), false);
        mutual = new FakeEmbeddingsServer(serverContext(), true);
    }

    @AfterAll
    static void stop() {
        https.close();
        mutual.close();
    }

    @BeforeEach
    void reset() {
        https.reset();
        mutual.reset();
    }

    private static SSLContext serverContext() throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Support.resource("tls/server.p12"))) {
            keys.load(in, "changeit".toCharArray());
        }
        KeyStore trust = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Support.resource("tls/trust.p12"))) {
            trust.load(in, "changeit".toCharArray());
        }
        KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keys, "changeit".toCharArray());
        javax.net.ssl.TrustManagerFactory trustFactory =
                javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        trustFactory.init(trust);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(factory.getKeyManagers(), trustFactory.getTrustManagers(), null);
        return context;
    }

    private static VectorStoreService service(FakeEmbeddingsServer server, Consumer<TlsConfig> tls) {
        EmbeddingModelConfig model = Support.model(server);
        tls.accept(model.getTls());
        return new VectorStoreService(
                java.util.Map.of("fake", model),
                java.util.Map.of("default", Support.inMemory("fake")),
                "default",
                Support.limits());
    }

    private static void assertWorks(VectorStoreService service) {
        assertThat(service.ingest(ingest("d", "some text")).chunkCount()).isEqualTo(1);
    }

    private static void assertRefused(VectorStoreService service) {
        assertThatThrownBy(() -> service.ingest(ingest("d", "some text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("model 'fake'");
    }

    @Test
    void aCaCertificateInPemFormTrustsTheServer() {
        assertWorks(service(
                https,
                tls -> tls.setCaCertificate(Support.resource("tls/ca.crt").toString())));
    }

    @Test
    void aTrustStoreTrustsTheServer() {
        assertWorks(service(https, tls -> {
            tls.setTrustStore(Support.resource("tls/trust.p12").toString());
            tls.setTrustStorePassword("changeit");
        }));
    }

    @Test
    void theJvmDefaultTrustStoreDoesNotKnowTheTestCaSoTheServerIsRefused() {
        // without a tls block the default client is used: the self-made CA is not trusted
        EmbeddingModelConfig model = Support.model(https);
        VectorStoreService plain = new VectorStoreService(
                java.util.Map.of("fake", model),
                java.util.Map.of("default", Support.inMemory("fake")),
                "default",
                Support.limits());
        assertRefused(plain);
        assertThat(https.authorizations()).isEmpty();
    }

    @Test
    void anotherCaIsRefused() {
        VectorStoreService other = service(
                https,
                tls -> tls.setCaCertificate(Support.resource("tls/other-ca.crt").toString()));
        assertRefused(other);
        assertThat(https.authorizations()).isEmpty();
    }

    @Test
    void aClientCertificateIsPresentedWhenTheServerAsksForOne() {
        assertWorks(service(mutual, tls -> {
            tls.setCaCertificate(Support.resource("tls/ca.crt").toString());
            tls.setKeyStore(Support.resource("tls/client.p12").toString());
            tls.setKeyStorePassword("changeit");
        }));
    }

    @Test
    void withoutAClientCertificateAMutualTlsServerRefuses() {
        VectorStoreService noCertificate = service(
                mutual,
                tls -> tls.setCaCertificate(Support.resource("tls/ca.crt").toString()));
        assertRefused(noCertificate);
        assertThat(mutual.authorizations()).isEmpty();
    }
}
