/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.opensearch.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The Operaton Spring Boot engine picks up the plugin and runs the connectors against a real OpenSearch. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.opensearch.connections.business.default-index=greetings",
            "operaton.extensions.connector.opensearch.connections.business.refresh=true"
        })
@Testcontainers
class StarterEngineIT {

    @SpringBootApplication
    static class App {}

    @Container
    static GenericContainer<?> opensearch = new GenericContainer<>("opensearchproject/opensearch:2.19.1")
            .withEnv("discovery.type", "single-node")
            .withEnv("DISABLE_SECURITY_PLUGIN", "true")
            .withEnv("DISABLE_INSTALL_DEMO_CONFIG", "true")
            .withEnv("OPENSEARCH_JAVA_OPTS", "-Xms512m -Xmx512m")
            .withTmpFs(Map.of(
                    "/tmp", "rw,size=128m,uid=1000,gid=1000",
                    "/usr/share/opensearch/data", "rw,size=384m,uid=1000,gid=1000",
                    "/usr/share/opensearch/logs", "rw,size=64m,uid=1000,gid=1000"))
            .withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/_cluster/health?wait_for_status=yellow&timeout=30s")
                    .forPort(9200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void uri(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.opensearch.connections.business.uris",
                () -> "http://%s:%d".formatted(opensearch.getHost(), opensearch.getMappedPort(9200)));
    }

    @Autowired
    RuntimeService runtimeService;

    @Test
    void connectorsRunInTheSpringBootEngine() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("id", "1", "text", "hello"));

        assertThat(runtimeService.getVariable(instance.getId(), "greeting")).isEqualTo("hello");
    }
}
