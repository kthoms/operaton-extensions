/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

import static io.github.kthoms.operaton.connector.couchdb.CouchDbSupport.in;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * CFG-9: with {@code resultAs=json} and no Spin on the class path, the step fails before any request reaches CouchDB
 * (a stub HTTP server counts the requests); the missing Spin is simulated with the package-private hook of SpinJson.
 */
class SpinMissingTest {

    private HttpServer server;
    private final AtomicInteger requests = new AtomicInteger();

    @BeforeEach
    void spinMissing() {
        SpinJson.simulateMissing = true;
    }

    @AfterEach
    void restore() {
        SpinJson.simulateMissing = false;
        if (server != null) {
            server.stop(0);
        }
    }

    private CouchDbOperations stub() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = "{\"_id\":\"d\",\"_rev\":\"1-a\",\"docs\":[],\"rows\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        CouchDbConnectionProperties p = new CouchDbConnectionProperties();
        p.setUrl("http://127.0.0.1:" + server.getAddress().getPort());
        p.setDefaultDatabase("inspections");
        return new CouchDbOperations(new CouchDbClientRegistry(Map.of("default", p)));
    }

    @Test
    void getFindAndViewWithResultAsJsonSendNoRequestWhenSpinIsMissing() throws Exception {
        CouchDbOperations operations = stub();

        assertThatThrownBy(() -> operations.execute(CouchDbOperation.GET, in("id", "d", "resultAs", "json")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("resultAs=json needs Operaton Spin");
        assertThatThrownBy(() -> operations.execute(
                        CouchDbOperation.FIND, in("selector", "{\"type\": \"x\"}", "resultAs", "json")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("resultAs=json needs Operaton Spin");
        assertThatThrownBy(() -> operations.execute(
                        CouchDbOperation.VIEW, in("designDoc", "dd", "view", "v", "resultAs", "json")))
                .isInstanceOf(CouchDbConnectorException.class)
                .hasMessageContaining("resultAs=json needs Operaton Spin");

        assertThat(requests).hasValue(0);
    }

    @Test
    void resultAsMapStillReachesTheServerWhenSpinIsMissing() throws Exception {
        CouchDbOperations operations = stub();

        operations.execute(CouchDbOperation.GET, in("id", "d", "resultAs", "map"));

        assertThat(requests).hasValue(1);
    }
}
