/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class WebhookConnectorPluginTest {

    private static StandaloneInMemProcessEngineConfiguration config(WebhookConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
        c.setJdbcUrl("jdbc:h2:mem:plugin-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
        c.setJobExecutorActivate(false);
        c.setProcessEnginePlugins(List.of(plugin));
        return c;
    }

    @Test
    void serverIsOffByDefaultAndHandlerIsAvailable() {
        WebhookConnectorPlugin plugin = new WebhookConnectorPlugin();
        plugin.setRoutes(List.of(WebhookRoute.builder("r")
                .processDefinitionKey("p")
                .allowUnauthenticated(true)
                .build()));
        assertThatThrownBy(plugin::getHandler).isInstanceOf(IllegalStateException.class);
        ProcessEngine engine = config(plugin).buildProcessEngine();
        try {
            assertThat(plugin.getHandler().routeIds()).containsExactly("r");
            assertThat(plugin.getServer()).isNull();
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void enabledServerAnswersAndClosesWithThePlugin() throws Exception {
        WebhookConnectorPlugin plugin = new WebhookConnectorPlugin();
        plugin.setRoutes(List.of(WebhookRoute.builder("r")
                .processDefinitionKey("missing")
                .allowUnauthenticated(true)
                .build()));
        plugin.setServerEnabled(true);
        plugin.setServerPort(0);
        ProcessEngine engine = config(plugin).buildProcessEngine();
        try {
            int port = plugin.getServer().port();
            HttpResponse<String> r = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/operaton-webhooks/r"))
                                    .POST(HttpRequest.BodyPublishers.ofString("x"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            // the definition is not deployed: a specific 500, not a connection error
            assertThat(r.statusCode()).isEqualTo(500);
            assertThat(r.body()).contains("target_not_found");
        } finally {
            engine.close();
            plugin.close();
        }
        assertThat(plugin.getServer()).isNull();
    }

    @Test
    void theConfiguredServerRequestTimeoutDisconnectsAClientThatStallsItsBody() throws Exception {
        WebhookConnectorPlugin plugin = serverPlugin(300);
        ProcessEngine engine = config(plugin).buildProcessEngine();
        try (java.net.Socket slow =
                new java.net.Socket("127.0.0.1", plugin.getServer().port())) {
            slow.setSoTimeout(10_000);
            java.io.OutputStream out = slow.getOutputStream();
            out.write(("POST /operaton-webhooks/r HTTP/1.1\r\nHost: localhost\r\n"
                            + "Content-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"aft")
                    .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            out.flush();
            int read;
            try {
                read = slow.getInputStream().read();
            } catch (java.net.SocketTimeoutException e) {
                throw new AssertionError("the server kept the connection of a client that stalled its body", e);
            } catch (java.io.IOException reset) {
                read = -1;
            }
            assertThat(read).as("connection closed without an answer").isEqualTo(-1);
        } finally {
            engine.close();
            plugin.close();
        }
    }

    @Test
    void aServerRequestTimeoutThatIsNotPositiveStopsStartup() {
        for (long invalid : new long[] {0, -1}) {
            WebhookConnectorPlugin plugin = serverPlugin(invalid);
            try {
                assertThatThrownBy(() -> config(plugin).buildProcessEngine())
                        .hasStackTraceContaining("serverRequestTimeoutMillis")
                        .hasStackTraceContaining("must be positive");
            } finally {
                plugin.close();
            }
        }
    }

    private static WebhookConnectorPlugin serverPlugin(long timeoutMillis) {
        WebhookConnectorPlugin plugin = new WebhookConnectorPlugin();
        plugin.setRoutes(List.of(WebhookRoute.builder("r")
                .processDefinitionKey("missing")
                .allowUnauthenticated(true)
                .build()));
        plugin.setServerEnabled(true);
        plugin.setServerPort(0);
        plugin.setServerRequestTimeoutMillis(timeoutMillis);
        return plugin;
    }
}
