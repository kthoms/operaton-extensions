/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.spring;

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
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The Operaton Spring Boot engine picks up the plugin and runs the connectors against a real CouchDB. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.couchdb.connections.business.username=admin",
            "operaton.extensions.connector.couchdb.connections.business.password=throwaway-test-password",
            "operaton.extensions.connector.couchdb.connections.business.default-database=greetings"
        })
@Testcontainers
class StarterEngineIT {

    @SpringBootApplication
    static class App {}

    @Container
    static GenericContainer<?> couchdb = new GenericContainer<>("couchdb:3.5.1")
            .withEnv("COUCHDB_USER", "admin")
            .withEnv("COUCHDB_PASSWORD", "throwaway-test-password")
            .withCopyToContainer(
                    Transferable.of("[couchdb]\nsingle_node = true\n"), "/opt/couchdb/etc/local.d/single-node.ini")
            .withTmpFs(Map.of("/opt/couchdb/data", "rw,size=256m,uid=5984,gid=5984"))
            .withExposedPorts(5984)
            .waitingFor(
                    Wait.forHttp("/_up").forPort(5984).forStatusCode(200).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void url(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.couchdb.connections.business.url",
                () -> "http://%s:%d".formatted(couchdb.getHost(), couchdb.getMappedPort(5984)));
    }

    @Autowired
    RuntimeService runtimeService;

    @Test
    void connectorsRunInTheSpringBootEngine() throws Exception {
        org.testcontainers.containers.Container.ExecResult created = couchdb.execInContainer(
                "curl", "-s", "-u", "admin:throwaway-test-password", "-X", "PUT", "http://127.0.0.1:5984/greetings");
        assertThat(created.getStdout()).contains("\"ok\":true");

        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("starter-lookup", Map.of("id", "g-1", "text", "hello"));

        assertThat(runtimeService.getVariable(instance.getId(), "greeting")).isEqualTo("hello");
        assertThat((String) runtimeService.getVariable(instance.getId(), "greetingRev"))
                .startsWith("1-");
    }
}
