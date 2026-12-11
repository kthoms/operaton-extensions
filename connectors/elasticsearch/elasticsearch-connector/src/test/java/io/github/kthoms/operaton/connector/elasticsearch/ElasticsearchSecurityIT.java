/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

import static io.github.kthoms.operaton.connector.elasticsearch.ElasticsearchSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** Authentication against a real Elasticsearch with security switched on: basic credentials and an API key. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ElasticsearchSecurityIT {

    private static final String PASSWORD = "s3cret-for-tests";

    private GenericContainer<?> elasticsearch;
    private String url;
    private String apiKey;

    @BeforeAll
    void startSecuredNode() throws Exception {
        elasticsearch = new GenericContainer<>(ElasticsearchSupport.IMAGE)
                .withEnv("discovery.type", "single-node")
                .withEnv("xpack.security.enabled", "true")
                // keep the transport simple: authentication is under test here, TLS is covered by the TLS test
                .withEnv("xpack.security.http.ssl.enabled", "false")
                .withEnv("ELASTIC_PASSWORD", PASSWORD)
                .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                .withTmpFs(Map.of(
                        "/tmp", "rw,size=128m,uid=1000,gid=1000",
                        "/usr/share/elasticsearch/data", "rw,size=384m,uid=1000,gid=1000",
                        "/usr/share/elasticsearch/logs", "rw,size=64m,uid=1000,gid=1000"))
                .withExposedPorts(9200)
                .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow&timeout=30s")
                        .forPort(9200)
                        .withBasicCredentials("elastic", PASSWORD)
                        .withStartupTimeout(Duration.ofMinutes(3)));
        elasticsearch.start();
        url = "http://" + elasticsearch.getHost() + ":" + elasticsearch.getMappedPort(9200);
        // an API key made by Elasticsearch itself, independent of the client under test
        HttpResponse<String> created = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create(url + "/_security/api_key"))
                                .header("Content-Type", "application/json")
                                .header(
                                        "Authorization",
                                        "Basic "
                                                + Base64.getEncoder()
                                                        .encodeToString(("elastic:" + PASSWORD)
                                                                .getBytes(StandardCharsets.UTF_8)))
                                .POST(HttpRequest.BodyPublishers.ofString("{\"name\": \"connector-test\"}"))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        JsonNode key = ElasticsearchSupport.JSON.readTree(created.body());
        apiKey = key.path("encoded").asText();
        assertThat(apiKey).isNotBlank();
    }

    @AfterAll
    void stop() {
        elasticsearch.stop();
    }

    private ElasticsearchOperations operations(ElasticsearchConnectionProperties p, ElasticsearchClientRegistry[] out) {
        p.setUris(List.of(url));
        p.setRefresh("true");
        out[0] = new ElasticsearchClientRegistry(Map.of("default", p));
        return new ElasticsearchOperations(out[0]);
    }

    private Map<String, Object> roundTrip(ElasticsearchConnectionProperties p) {
        ElasticsearchClientRegistry[] registry = new ElasticsearchClientRegistry[1];
        try {
            ElasticsearchOperations operations = operations(p, registry);
            String index = ElasticsearchSupport.uniqueIndex();
            operations.execute(
                    ElasticsearchOperation.INDEX, in("index", index, "id", "1", "document", Map.of("name", "secured")));
            return operations.execute(ElasticsearchOperation.GET, in("index", index, "id", "1"));
        } finally {
            registry[0].close();
        }
    }

    @Test
    void basicCredentialsAreAccepted() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUsername("elastic");
        p.setPassword(PASSWORD);

        assertThat(roundTrip(p)).containsEntry("found", true).containsEntry("result", Map.of("name", "secured"));
    }

    @Test
    void anApiKeyIsAccepted() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setApiKey(apiKey);

        assertThat(roundTrip(p)).containsEntry("found", true).containsEntry("result", Map.of("name", "secured"));
    }

    @Test
    void aWrongPasswordFailsWithStatus401AndNeverShowsTheCredentials() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setUsername("elastic");
        p.setPassword("not-the-password");

        assertThatThrownBy(() -> roundTrip(p))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("HTTP 401")
                .hasMessageContaining("security_exception")
                .hasMessageNotContaining("not-the-password")
                .satisfies(e -> assertThat(((ElasticsearchConnectorException) e).getStatus())
                        .isEqualTo(401));
    }

    @Test
    void aWrongApiKeyFailsWithStatus401() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
        p.setApiKey(Base64.getEncoder().encodeToString("nope:nope".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> roundTrip(p))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("HTTP 401");
    }

    @Test
    void noCredentialsFailWithStatus401() {
        assertThatThrownBy(() -> roundTrip(new ElasticsearchConnectionProperties()))
                .isInstanceOf(ElasticsearchConnectorException.class)
                .hasMessageContaining("HTTP 401");
    }
}
