/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import static io.github.kthoms.operaton.connector.vectorstore.Support.ingest;
import static io.github.kthoms.operaton.connector.vectorstore.Support.search;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.GenericContainer;

/**
 * The connection to pgvector over TLS: verification against a configured CA (never only a default), the
 * refusal of a plaintext connection by a TLS-only server, and a client certificate for mutual TLS. Two
 * real servers that accept only TLS connections, one of which also demands a client certificate.
 */
class PgVectorTlsTest {

    static FakeEmbeddingsServer fake;
    static GenericContainer<?> tlsOnly;
    static GenericContainer<?> mutual;

    @BeforeAll
    static void start() {
        fake = new FakeEmbeddingsServer();
        tlsOnly = PgVectorServer.tlsServer(false);
        mutual = PgVectorServer.tlsServer(true);
        tlsOnly.start();
        mutual.start();
    }

    @AfterAll
    static void stop() {
        fake.close();
        tlsOnly.stop();
        mutual.stop();
    }

    private static VectorStoreService service(GenericContainer<?> server, Consumer<StoreConfig> ssl) {
        StoreConfig config = new StoreConfig();
        config.setType("pgvector");
        config.setEmbeddingModel("fake");
        config.setHost(server.getHost());
        config.setPort(server.getMappedPort(5432));
        config.setDatabase("vectors");
        config.setUser("vector");
        config.setPassword("vector-secret");
        config.setDimension(FakeEmbeddingsServer.DIMENSIONS);
        config.setTable("t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        config.setTimeout(Duration.ofSeconds(10));
        ssl.accept(config);
        return Support.service(fake, config, Support.limits());
    }

    private static String ca() {
        return Support.resource("tls/ca.crt").toString();
    }

    private static void assertWorks(VectorStoreService service) {
        service.ingest(ingest("d", "some text about tls"));
        assertThat(service.search(search("tls text")).matches()).hasSize(1);
    }

    private static void assertRefused(VectorStoreService service) {
        assertThatThrownBy(() -> service.ingest(ingest("d", "some text")))
                .isInstanceOf(VectorStoreException.class)
                .hasMessageContaining("pgvector table");
    }

    @Test
    void verifyFullWithTheConfiguredCaConnectsOverTls() {
        assertWorks(service(tlsOnly, c -> {
            c.setSslMode("verify-full");
            c.setSslRootCert(ca());
        }));
    }

    @Test
    void verifyFullWithoutTheCaRefusesTheServer() {
        assertRefused(service(tlsOnly, c -> c.setSslMode("verify-full")));
    }

    @Test
    void verifyFullWithAnotherCaRefusesTheServer() {
        assertRefused(service(tlsOnly, c -> {
            c.setSslMode("verify-full");
            c.setSslRootCert(Support.resource("tls/other-ca.crt").toString());
        }));
    }

    @Test
    void aPlaintextConnectionIsRefusedByATlsOnlyServer() {
        assertRefused(service(tlsOnly, c -> c.setSslMode("disable")));
    }

    @Test
    void aClientCertificateIsPresentedForMutualTls(@TempDir Path dir) throws IOException {
        // pgjdbc refuses a key file with group or world access on POSIX systems: use a 0600 copy
        Path key = dir.resolve("client.pk8");
        Files.copy(Support.resource("tls/client.pk8"), key);
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"));
        }
        assertWorks(service(mutual, c -> {
            c.setSslMode("verify-full");
            c.setSslRootCert(ca());
            c.setSslCert(Support.resource("tls/client.crt").toString());
            c.setSslKey(key.toString());
        }));
    }

    @Test
    void withoutAClientCertificateAMutualTlsServerRefuses() {
        assertRefused(service(mutual, c -> {
            c.setSslMode("verify-full");
            c.setSslRootCert(ca());
        }));
    }
}
