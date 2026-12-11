/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.spring;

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
import org.testcontainers.elasticsearch.ElasticsearchContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The Operaton Spring Boot engine picks up the plugin and runs the connectors against a real Elasticsearch. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.elasticsearch.connections.business.default-index=greetings",
            "operaton.extensions.connector.elasticsearch.connections.business.refresh=true"
        })
@Testcontainers
class StarterEngineIT {

    @SpringBootApplication
    static class App {}

    @Container
    static ElasticsearchContainer elasticsearch = new ElasticsearchContainer(
                    // the build runs every Elasticsearch line it claims: -Delasticsearch.image picks the image
                    System.getProperty("elasticsearch.image", "docker.elastic.co/elasticsearch/elasticsearch:8.19.6"))
            .withEnv("xpack.security.enabled", "false")
            .withEnv("discovery.type", "single-node")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            // scratch space and data in memory: nothing is written to the container layer or to a volume
            .withTmpFs(Map.of(
                    "/tmp", "rw,size=128m,uid=1000,gid=1000",
                    "/usr/share/elasticsearch/data", "rw,size=384m,uid=1000,gid=1000",
                    "/usr/share/elasticsearch/logs", "rw,size=64m,uid=1000,gid=1000"))
            .withStartupTimeout(Duration.ofMinutes(3));

    @DynamicPropertySource
    static void uri(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.elasticsearch.connections.business.uris",
                () -> "http://" + elasticsearch.getHttpHostAddress());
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
