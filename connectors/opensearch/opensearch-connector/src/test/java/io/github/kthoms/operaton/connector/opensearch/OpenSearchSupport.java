/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * One real single-node OpenSearch 2.x (security disabled, 512 MB heap) shared by the integration tests of the JVM, plus
 * an independent REST helper to look at what the connector wrote. The container is stopped by Testcontainers' resource
 * reaper when the JVM exits.
 */
final class OpenSearchSupport {

    static final String IMAGE = "opensearchproject/opensearch:2.19.1";
    static final ObjectMapper JSON = new ObjectMapper();

    /** Created on first use, so tests that do not need OpenSearch never touch Docker. */
    private static final class Holder {
        static final GenericContainer<?> OPENSEARCH = new GenericContainer<>(IMAGE)
                .withEnv("discovery.type", "single-node")
                .withEnv("DISABLE_SECURITY_PLUGIN", "true")
                .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "true")
                .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
                // scratch space and data in memory: nothing is written to the container layer or to a volume
                .withTmpFs(Map.of(
                        "/tmp", "rw,size=128m,uid=1000,gid=1000",
                        "/usr/share/opensearch/data", "rw,size=384m,uid=1000,gid=1000",
                        "/usr/share/opensearch/logs", "rw,size=64m,uid=1000,gid=1000"))
                .withExposedPorts(9200)
                .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow&timeout=30s")
                        .forPort(9200)
                        .withStartupTimeout(Duration.ofMinutes(3)));
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private OpenSearchSupport() {}

    /** The base URL of the shared container; starts it on first use. */
    static synchronized String url() {
        if (!Holder.OPENSEARCH.isRunning()) {
            Holder.OPENSEARCH.start();
        }
        return "http://" + Holder.OPENSEARCH.getHost() + ":" + Holder.OPENSEARCH.getMappedPort(9200);
    }

    /** Connection settings for the container; every write is visible to search at once unless a test says otherwise. */
    static OpenSearchConnectionProperties properties() {
        OpenSearchConnectionProperties p = new OpenSearchConnectionProperties();
        p.setUris(List.of(url()));
        p.setRefresh("true");
        return p;
    }

    /** A fresh index name, so that tests never see each other's data. */
    static String uniqueIndex() {
        return "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** Sends a request straight to OpenSearch; a 503 (shards of a fresh index not started yet) is tried again for a few seconds. */
    static JsonNode request(String method, String path, String body) {
        for (int attempt = 0; ; attempt++) {
            try {
                HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url() + path))
                        .header("Content-Type", "application/json")
                        .method(
                                method,
                                body == null
                                        ? HttpRequest.BodyPublishers.noBody()
                                        : HttpRequest.BodyPublishers.ofString(body));
                HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 503 && attempt < 25) {
                    Thread.sleep(200);
                    continue;
                }
                if (response.statusCode() >= 300) {
                    throw new IllegalStateException(
                            method + " " + path + " -> " + response.statusCode() + " " + response.body());
                }
                return JSON.readTree(response.body());
            } catch (IOException e) {
                throw new IllegalStateException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    static void createIndex(String index, String mappingsJson) {
        request("PUT", "/" + index, mappingsJson == null ? null : "{\"mappings\":" + mappingsJson + "}");
    }

    /** The _source of a document, or null when it does not exist (after a refresh). */
    static JsonNode source(String index, String id) {
        request("POST", "/" + index + "/_refresh", null);
        JsonNode hits = request("POST", "/" + index + "/_search", "{\"query\":{\"ids\":{\"values\":[\"" + id + "\"]}}}")
                .path("hits")
                .path("hits");
        return hits.isEmpty() ? null : hits.get(0).path("_source");
    }

    static long count(String index) {
        request("POST", "/" + index + "/_refresh", null);
        return request("GET", "/" + index + "/_count", null).path("count").asLong();
    }
}
