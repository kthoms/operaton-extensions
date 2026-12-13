/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventRoute;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

/** The plugin's {@code serverRequestTimeoutMillis} reaches the server, and a value that is not positive stops startup. */
class ServerRequestTimeoutWiringTest {

    private static CloudEventsConnectorPlugin plugin(long timeoutMillis) {
        CloudEventsConnectorPlugin plugin = new CloudEventsConnectorPlugin();
        plugin.setRoutes(List.of(CloudEventRoute.builder("r")
                .type("t")
                .processDefinitionKey("missing")
                .build()));
        plugin.setAllowUnauthenticated(true);
        plugin.setServerEnabled(true);
        plugin.setServerHost("127.0.0.1");
        plugin.setServerPort(0);
        plugin.setServerRequestTimeoutMillis(timeoutMillis);
        return plugin;
    }

    private static StandaloneInMemProcessEngineConfiguration config(CloudEventsConnectorPlugin plugin) {
        StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
        c.setJdbcUrl("jdbc:h2:mem:ce-timeout-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
        c.setJobExecutorActivate(false);
        c.setProcessEnginePlugins(List.of(plugin));
        return c;
    }

    @Test
    void theConfiguredTimeoutDisconnectsAClientThatStallsItsBody() throws Exception {
        CloudEventsConnectorPlugin plugin = plugin(300);
        ProcessEngine engine = config(plugin).buildProcessEngine();
        try (Socket slow = new Socket("127.0.0.1", plugin.getServer().port())) {
            slow.setSoTimeout(10_000);
            OutputStream out = slow.getOutputStream();
            out.write(("POST /operaton-cloudevents HTTP/1.1\r\nHost: localhost\r\n"
                            + "Content-Type: application/json\r\nContent-Length: 100\r\n\r\n{\"aft")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = slow.getInputStream();
            int read;
            try {
                read = in.read();
            } catch (SocketTimeoutException e) {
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
    void aTimeoutThatIsNotPositiveStopsStartup() {
        for (long invalid : new long[] {0, -1}) {
            CloudEventsConnectorPlugin plugin = plugin(invalid);
            try {
                assertThatThrownBy(() -> config(plugin).buildProcessEngine())
                        .hasStackTraceContaining("serverRequestTimeoutMillis")
                        .hasStackTraceContaining("must be positive");
            } finally {
                plugin.close();
            }
        }
    }
}
