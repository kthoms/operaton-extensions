/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.spring;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The Operaton Spring Boot engine picks up the plugin the starter configures: the {@code rss-fetch} connector (found
 * through the connect plugin) and the {@code ${rss}} delegate bean (resolved from the Spring context) read a feed from
 * a local HTTP server. {@code starter-fetch.bpmn} in {@code src/test/resources/processes} is deployed by the engine's
 * auto-deployment.
 */
@SpringBootTest(
        classes = StarterEngineTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:rss-starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.bpm.generic-properties.properties.historyTimeToLive=P1D"
        })
class StarterEngineTest {

    static final WireMockServer SERVER =
            new WireMockServer(WireMockConfiguration.options().dynamicPort());

    static {
        SERVER.start();
        SERVER.stubFor(get(urlEqualTo("/feed.xml"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/rss+xml")
                        .withBody("""
                                <?xml version="1.0" encoding="UTF-8"?>
                                <rss version="2.0"><channel><title>Notices</title>
                                  <item><guid>n-2</guid><title>Second</title><pubDate>Mon, 02 Mar 2026 09:00:00 GMT</pubDate></item>
                                  <item><guid>n-1</guid><title>First</title><pubDate>Sun, 01 Mar 2026 09:00:00 GMT</pubDate></item>
                                </channel></rss>
                                """)));
    }

    @DynamicPropertySource
    static void rss(DynamicPropertyRegistry registry) {
        registry.add("operaton.extensions.connector.rss.allowed-hosts", () -> "127.0.0.1:" + SERVER.port());
        registry.add("operaton.extensions.connector.rss.allow-insecure-http", () -> "true");
    }

    @AfterAll
    static void stopServer() {
        SERVER.stop();
    }

    @SpringBootApplication
    static class App {}

    @Autowired
    RuntimeService runtimeService;

    @Test
    void theConnectorAndTheDelegateRunInTheSpringBootEngine() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "starter-fetch", Map.of("feedUrl", "http://127.0.0.1:" + SERVER.port() + "/feed.xml"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> entries =
                (List<Map<String, Object>>) runtimeService.getVariable(instance.getId(), "entries");
        assertThat(entries).extracting(e -> e.get("id")).containsExactly("n-1", "n-2");
        assertThat(runtimeService.getVariable(instance.getId(), "lastId")).isEqualTo("n-2");
        assertThat(runtimeService.getVariable(instance.getId(), "newerCount")).isEqualTo(0);
        assertThat(runtimeService.getVariable(instance.getId(), "markerFound")).isEqualTo(true);
    }
}
