/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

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
import org.testcontainers.elasticsearch.ElasticsearchContainer;

/**
 * One real single-node Elasticsearch (security disabled, 512 MB heap) shared by the integration tests of the JVM, plus
 * an independent REST helper (the JDK's HTTP client, not the Elasticsearch client under test) to look at what the
 * connector wrote. The image is {@value #DEFAULT_IMAGE} unless {@code -Delasticsearch.image=...} says otherwise. The
 * container is stopped by Testcontainers' resource reaper when the JVM exits.
 */
final class ElasticsearchSupport {

    static final String DEFAULT_IMAGE = "docker.elastic.co/elasticsearch/elasticsearch:8.19.6";
    static final String IMAGE = System.getProperty("elasticsearch.image", DEFAULT_IMAGE);
    static final ObjectMapper JSON = new ObjectMapper();

    /** Created on first use, so tests that do not need Elasticsearch never touch Docker. */
    private static final class Holder {
        static final ElasticsearchContainer ELASTICSEARCH = new ElasticsearchContainer(IMAGE)
                .withEnv("xpack.security.enabled", "false")
                .withEnv("discovery.type", "single-node")
                .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
                // scratch space and data in memory: nothing is written to the container layer or to a volume
                .withTmpFs(Map.of(
                        "/tmp", "rw,size=128m,uid=1000,gid=1000",
                        "/usr/share/elasticsearch/data", "rw,size=384m,uid=1000,gid=1000",
                        "/usr/share/elasticsearch/logs", "rw,size=64m,uid=1000,gid=1000"))
                .withStartupTimeout(Duration.ofMinutes(3));
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private ElasticsearchSupport() {}

    /** The base URL of the shared container; starts it on first use. */
    static synchronized String url() {
        if (!Holder.ELASTICSEARCH.isRunning()) {
            Holder.ELASTICSEARCH.start();
        }
        return "http://" + Holder.ELASTICSEARCH.getHttpHostAddress();
    }

    /** Connection settings for the container; every write is visible to search at once unless a test says otherwise. */
    static ElasticsearchConnectionProperties properties() {
        ElasticsearchConnectionProperties p = new ElasticsearchConnectionProperties();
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

    /** Sends a request straight to Elasticsearch; a 503 (shards of a fresh index not started yet) is tried again for a few seconds. */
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
