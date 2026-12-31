/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;

/**
 * One real single-node CouchDB 3 shared by the integration tests of the JVM, plus an independent HTTP helper to set up
 * databases and design documents and to look at what the connector wrote. The container keeps its data in memory and
 * is stopped by Testcontainers' resource reaper when the JVM exits. The admin password is a throwaway test value.
 */
final class CouchDbSupport {

    static final String IMAGE = "couchdb:3.5.1";
    static final String USER = "admin";
    static final String PASSWORD = "throwaway-test-password";
    static final ObjectMapper JSON = new ObjectMapper();

    /** Created on first use, so tests that do not need CouchDB never touch Docker. */
    private static final class Holder {
        static final GenericContainer<?> COUCHDB = new GenericContainer<>(IMAGE)
                .withEnv("COUCHDB_USER", USER)
                .withEnv("COUCHDB_PASSWORD", PASSWORD)
                // single node: CouchDB creates its system databases itself
                .withCopyToContainer(
                        Transferable.of("[couchdb]\nsingle_node = true\n"), "/opt/couchdb/etc/local.d/single-node.ini")
                .withTmpFs(Map.of("/opt/couchdb/data", "rw,size=256m,uid=5984,gid=5984"))
                .withExposedPorts(5984)
                .waitingFor(Wait.forHttp("/_up")
                        .forPort(5984)
                        .forStatusCode(200)
                        .withStartupTimeout(Duration.ofMinutes(2)));
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private CouchDbSupport() {}

    /** The base URL of the shared container; starts it on first use. */
    static synchronized String url() {
        if (!Holder.COUCHDB.isRunning()) {
            Holder.COUCHDB.start();
        }
        return "http://" + Holder.COUCHDB.getHost() + ":" + Holder.COUCHDB.getMappedPort(5984);
    }

    /** Connection settings for the container with the admin credentials. */
    static CouchDbConnectionProperties properties() {
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl(url());
        p.setUsername(USER);
        p.setPassword(PASSWORD);
        return p;
    }

    /** A fresh, created database, so that tests never see each other's data. */
    static String newDatabase() {
        String name = "t" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        request("PUT", "/" + name, null);
        return name;
    }

    static Map<String, Object> in(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** Sends a request straight to CouchDB as admin and returns the JSON answer; any status of 300 or more fails. */
    static JsonNode request(String method, String path, String body) {
        Response response = send(method, path, body);
        if (response.status() >= 300) {
            throw new IllegalStateException(method + " " + path + " -> " + response.status() + " " + response.body());
        }
        return response.json();
    }

    /** Sends a request straight to CouchDB as admin. */
    static Response send(String method, String path, String body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url() + path))
                    .header("Content-Type", "application/json")
                    .header(
                            "Authorization",
                            "Basic "
                                    + Base64.getEncoder()
                                            .encodeToString((USER + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8)))
                    .method(
                            method,
                            body == null
                                    ? HttpRequest.BodyPublishers.noBody()
                                    : HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The current document, or null when it does not exist. */
    static JsonNode document(String database, String id) {
        Response response = send("GET", "/" + database + "/" + id, null);
        if (response.status() == 404) {
            return null;
        }
        if (response.status() >= 300) {
            throw new IllegalStateException("GET " + id + " -> " + response.status() + " " + response.body());
        }
        return response.json();
    }

    /** Stores a document directly and returns its new revision. */
    static String store(String database, String id, String json) {
        return request("PUT", "/" + database + "/" + id, json).path("rev").asText();
    }

    record Response(int status, String body) {
        JsonNode json() {
            try {
                return JSON.readTree(body);
            } catch (IOException e) {
                throw new IllegalStateException("not JSON: " + body, e);
            }
        }
    }
}
