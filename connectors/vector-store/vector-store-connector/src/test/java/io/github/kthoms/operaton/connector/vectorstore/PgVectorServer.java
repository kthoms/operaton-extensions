/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vectorstore;

import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** One real PostgreSQL with the pgvector extension per test JVM, started on first use. */
public final class PgVectorServer {

    public static final String IMAGE = "pgvector/pgvector:pg17";

    private static final PostgreSQLContainer CONTAINER = new PostgreSQLContainer(
                    DockerImageName.parse(IMAGE).asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("vectors")
            .withUsername("vector")
            .withPassword("vector-secret")
            .withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    static {
        CONTAINER.start();
    }

    private PgVectorServer() {}

    /** A store config for the shared server with a table of its own. */
    public static StoreConfig store(String embeddingModel, int dimension) {
        StoreConfig config = new StoreConfig();
        config.setType("pgvector");
        config.setEmbeddingModel(embeddingModel);
        config.setHost(CONTAINER.getHost());
        config.setPort(CONTAINER.getMappedPort(5432));
        config.setDatabase(CONTAINER.getDatabaseName());
        config.setUser(CONTAINER.getUsername());
        config.setPassword(CONTAINER.getPassword());
        config.setDimension(dimension);
        config.setTable("t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12));
        return config;
    }

    /** A JDBC connection of the test itself, to assert against the database. */
    public static java.sql.Connection connection() throws java.sql.SQLException {
        return java.sql.DriverManager.getConnection(
                CONTAINER.getJdbcUrl(), CONTAINER.getUsername(), CONTAINER.getPassword());
    }

    /**
     * A pgvector server that only accepts TLS connections, with the test server certificate. With
     * {@code requireClientCertificate} it also demands a client certificate signed by the test CA.
     */
    public static GenericContainer<?> tlsServer(boolean requireClientCertificate) {
        String hba = requireClientCertificate
                ? "local all all trust\nhostssl all all all scram-sha-256 clientcert=verify-ca\nhost all all all reject\n"
                : "local all all trust\nhostssl all all all scram-sha-256\nhost all all all reject\n";
        GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(IMAGE))
                .withEnv("POSTGRES_PASSWORD", "vector-secret")
                .withEnv("POSTGRES_USER", "vector")
                .withEnv("POSTGRES_DB", "vectors")
                .withExposedPorts(5432)
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/server.crt"), "/tls-src/server.crt")
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/server.key"), "/tls-src/server.key")
                .withCopyFileToContainer(MountableFile.forClasspathResource("tls/ca.crt"), "/tls-src/ca.crt")
                .withCreateContainerCmdModifier(cmd -> cmd.withEntrypoint(
                        "sh",
                        "-c",
                        "mkdir -p /tls && cp /tls-src/* /tls/ && chown -R postgres:postgres /tls && chmod 600 /tls/server.key"
                                + " && printf '" + hba
                                + "' > /tls/pg_hba.conf && chown postgres:postgres /tls/pg_hba.conf"
                                + " && exec docker-entrypoint.sh postgres -c ssl=on -c ssl_cert_file=/tls/server.crt"
                                + " -c ssl_key_file=/tls/server.key -c ssl_ca_file=/tls/ca.crt"
                                + " -c hba_file=/tls/pg_hba.conf"))
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2));
        return container;
    }
}
