/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GcpConnectionRegistryTest {

    private static GcpConnectionRegistry registry(Map<String, GcpConnectionConfig> configs, String def) {
        return new GcpConnectionRegistry(configs, def, DeliveryFailureHandler.logging());
    }

    private static GcpConnectionConfig config() {
        GcpConnectionConfig c = new GcpConnectionConfig();
        c.setEmulatorHost("localhost:8085");
        c.setProjectId("p");
        return c;
    }

    @Test
    void resolvesDefaultAndNamedConnections() {
        try (GcpConnectionRegistry one = registry(Map.of("a", config()), null);
                GcpConnectionRegistry two = registry(Map.of("a", config(), "b", config()), "b")) {
            assertThat(one.connection(null).name()).isEqualTo("a");
            assertThat(two.connection(null).name()).isEqualTo("b");
            assertThat(two.connection("a").name()).isEqualTo("a");
            assertThatThrownBy(() -> two.connection("zzz"))
                    .hasMessageContaining("Unknown Google Cloud connection 'zzz'");
        }
        try (GcpConnectionRegistry two = registry(Map.of("a", config(), "b", config()), null)) {
            assertThatThrownBy(() -> two.connection(null)).hasMessageContaining("no default");
        }
    }

    @Test
    void invalidConfigurationFailsAtStartup(@TempDir Path dir) throws Exception {
        assertThatThrownBy(() -> registry(Map.of(), null))
                .hasMessageContaining("No Google Cloud connection configured");
        assertThatThrownBy(() -> registry(Map.of("a", config()), "x"))
                .hasMessageContaining("default Google Cloud connection 'x'");
        GcpConnectionConfig both = config();
        both.setCredentialsFile(Files.writeString(dir.resolve("key.json"), "{}").toString());
        assertThatThrownBy(() -> registry(Map.of("a", both), null)).hasMessageContaining("mutually exclusive");
        GcpConnectionConfig withEndpoint = config();
        withEndpoint.setEndpoint("pubsub.googleapis.com:443");
        assertThatThrownBy(() -> registry(Map.of("a", withEndpoint), null)).hasMessageContaining("mutually exclusive");
        GcpConnectionConfig scheme = config();
        scheme.setEmulatorHost("http://localhost:8085");
        assertThatThrownBy(() -> registry(Map.of("a", scheme), null)).hasMessageContaining("host:port");
        GcpConnectionConfig port = config();
        port.setEmulatorHost("localhost:99999");
        assertThatThrownBy(() -> registry(Map.of("a", port), null)).hasMessageContaining("host:port");
        GcpConnectionConfig missingFile = new GcpConnectionConfig();
        missingFile.setCredentialsFile(dir.resolve("nope.json").toString());
        assertThatThrownBy(() -> registry(Map.of("a", missingFile), null)).hasMessageContaining("credentials-file");
        GcpConnectionConfig timeout = config();
        timeout.setPublishTimeout(Duration.ofSeconds(9));
        assertThatThrownBy(() -> registry(Map.of("a", timeout), null)).hasMessageContaining("publish-timeout");
        GcpConnectionConfig queue = config();
        queue.setMaxQueuedMessagesPerKey(0);
        assertThatThrownBy(() -> registry(Map.of("a", queue), null))
                .hasMessageContaining("max-queued-messages-per-key must be at least 1");
    }

    @Test
    void resourceNamesAreResolvedAgainstTheProjectAndMalformedOnesFail() {
        try (GcpConnectionRegistry registry = registry(Map.of("a", config()), null)) {
            GcpConnection connection = registry.connection("a");
            assertThat(connection.topic("t").toString()).isEqualTo("projects/p/topics/t");
            assertThat(connection.topic("projects/other/topics/t").toString()).isEqualTo("projects/other/topics/t");
            assertThat(connection.subscription("s").toString()).isEqualTo("projects/p/subscriptions/s");
            for (String bad :
                    new String[] {"a/b", "projects/p/subscriptions/s", "projects/p/topics", "projects//topics/t", " "
                    }) {
                assertThatThrownBy(() -> connection.topic(bad)).as(bad).isInstanceOf(GcpPubSubException.class);
            }
            assertThatThrownBy(() -> connection.subscription("projects/p/topics/t"))
                    .hasMessageContaining("subscription name is not valid");
        }
    }

    @Test
    void secretsNeverAppearInToStringAndTheKeyFileIsNotReadWhenItIsNotAKey(@TempDir Path dir) throws Exception {
        GcpConnectionConfig c = new GcpConnectionConfig();
        c.setCredentialsFile(Files.writeString(dir.resolve("key.json"), "{\"private_key\":\"TOPSECRETKEY\"}")
                .toString());
        assertThat(c.toString()).doesNotContain("TOPSECRETKEY").contains("key-file");
        c.setProjectId("p");
        try (GcpConnectionRegistry registry = registry(Map.of("a", c), null)) {
            assertThatThrownBy(() -> registry.connection("a"))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("cannot read the credentials-file")
                    .hasMessageNotContaining("TOPSECRETKEY");
        }
    }

    @Test
    void currentFailsOutsideACommand() {
        assertThatThrownBy(GcpConnectionRegistry::current).hasMessageContaining("process engine command");
    }

    private static String serviceAccountKey() throws Exception {
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + java.util.Base64.getMimeEncoder(64, "\n".getBytes())
                        .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return "{\"type\":\"service_account\",\"client_id\":\"1\",\"client_email\":\"sa@p.iam.gserviceaccount.com\","
                + "\"private_key_id\":\"k1\",\"private_key\":"
                + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(pem) + "}";
    }

    @Test
    void aServiceAccountKeyIsAcceptedAndOtherCredentialTypesAreRejected(@TempDir Path dir) throws Exception {
        GcpConnectionConfig serviceAccount = new GcpConnectionConfig();
        serviceAccount.setProjectId("p");
        serviceAccount.setCredentialsFile(
                Files.writeString(dir.resolve("sa.json"), serviceAccountKey()).toString());
        try (GcpConnectionRegistry registry = registry(Map.of("a", serviceAccount), null)) {
            assertThat(registry.connection("a").name()).isEqualTo("a");
        }

        // an external account would make the client fetch tokens from a URL or run a program
        GcpConnectionConfig external = new GcpConnectionConfig();
        external.setProjectId("p");
        external.setCredentialsFile(Files.writeString(
                        dir.resolve("external.json"),
                        "{\"type\":\"external_account\",\"audience\":\"x\",\"subject_token_type\":\"y\","
                                + "\"token_url\":\"http://localhost:1/token\","
                                + "\"credential_source\":{\"file\":\"/etc/passwd\"}}")
                .toString());
        try (GcpConnectionRegistry registry = registry(Map.of("a", external), null)) {
            assertThatThrownBy(() -> registry.connection("a"))
                    .isInstanceOf(GcpPubSubException.class)
                    .hasMessageContaining("cannot read the credentials-file");
        }
    }
}
