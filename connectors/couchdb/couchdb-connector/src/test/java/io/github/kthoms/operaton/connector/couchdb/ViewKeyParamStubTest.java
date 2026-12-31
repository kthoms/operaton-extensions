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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The documented escape hatch of the null-key refusal (README, view section) and the 202 / blank-key siblings. */
class ViewKeyParamStubTest {

    private HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private CouchDbOperations stub(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " "
                    + exchange.getRequestURI().getRawPath() + "?"
                    + exchange.getRequestURI().getRawQuery() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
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
    void aParamPlaceholderWithANullValueSendsAJsonNullKey() throws Exception {
        CouchDbOperations ops = stub(200, "{\"total_rows\":1,\"offset\":0,\"rows\":[]}");
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("k", null);

        ops.execute(
                CouchDbOperation.VIEW,
                in("designDoc", "d", "view", "v", "key", "{\"$param\": \"k\"}", "parameters", parameters));

        assertThat(requests).hasSize(1);
        assertThat(requests.get(0)).contains("\"key\":null");
    }

    @Test
    void aBlankKeysInputFailsWithoutARequest() throws Exception {
        CouchDbOperations ops = stub(200, "{\"total_rows\":1,\"offset\":0,\"rows\":[]}");

        assertThatThrownBy(() -> ops.execute(CouchDbOperation.VIEW, in("designDoc", "d", "view", "v", "keys", " ")))
                .isInstanceOf(CouchDbConnectorException.class);
        assertThat(requests).isEmpty();
    }

    @Test
    void aPutWithARevisionAnsweredWith202StillFailsAndSendsExactlyOneRequest() throws Exception {
        CouchDbOperations ops = stub(202, "{\"ok\":true,\"id\":\"x\",\"rev\":\"3-abc\"}");

        assertThatThrownBy(() ->
                        ops.execute(CouchDbOperation.PUT, in("id", "x", "rev", "2-abc", "document", "{\"v\": 2}")))
                .isInstanceOfSatisfying(CouchDbConnectorException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(202);
                    assertThat(e.getMessage()).contains("202 Accepted").contains("read the document before retrying");
                });
        assertThat(requests).hasSize(1);
    }
}
