/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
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

/** The auto-configured connector runs in a Spring Boot engine against a real Solr. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.solr.connections.business.collection=documents",
            "operaton.extensions.connector.solr.connections.business.commit=soft"
        })
@Testcontainers
class StarterEngineIT {

    @SpringBootApplication
    static class App {}

    @Container
    @SuppressWarnings("resource")
    static GenericContainer<?> solr = new GenericContainer<>(
                    // the starter runs the default Solr image (10.1) only; -Dsolr.image picks another one
                    System.getProperty("solr.image", "solr:10.1.0-slim"))
            .withExposedPorts(8983)
            .withEnv("SOLR_ULIMIT_CHECKS", "false")
            // data in memory: nothing is written to the container layer or to a volume
            .withTmpFs(Map.of("/var/solr", "rw,size=512m,uid=8983,gid=8983"))
            .withCommand("solr-precreate", "documents")
            .waitingFor(Wait.forHttp("/solr/documents/admin/ping")
                    .forPort(8983)
                    .forStatusCode(200)
                    .withStartupTimeout(Duration.ofMinutes(3)));

    @DynamicPropertySource
    static void url(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.solr.connections.business.base-url",
                () -> "http://" + solr.getHost() + ":" + solr.getMappedPort(8983) + "/solr");
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Test
    void connectorsRunInTheSpringBootEngine() {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("starter-search", Map.of("id", "1", "text", "hello"));

        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("greeting")
                        .singleResult()
                        .getValue())
                .isEqualTo("hello");
    }
}
