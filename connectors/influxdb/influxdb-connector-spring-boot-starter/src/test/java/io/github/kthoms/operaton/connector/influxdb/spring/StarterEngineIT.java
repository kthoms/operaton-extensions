/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.spring;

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

/** The Operaton Spring Boot engine picks up the plugin and runs the connectors against a real InfluxDB 2.7. */
@SpringBootTest(
        classes = StarterEngineIT.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:starter-engine;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.connector.influxdb.connections.default.org=plant",
            "operaton.extensions.connector.influxdb.connections.default.bucket=sensors",
            "operaton.extensions.connector.influxdb.connections.default.token=starter-throwaway-token-0123456789"
        })
@Testcontainers
class StarterEngineIT {

    @SpringBootApplication
    static class App {}

    @Container
    static GenericContainer<?> influx = new GenericContainer<>("influxdb:2.7.12")
            .withEnv("DOCKER_INFLUXDB_INIT_MODE", "setup")
            .withEnv("DOCKER_INFLUXDB_INIT_USERNAME", "admin")
            .withEnv("DOCKER_INFLUXDB_INIT_PASSWORD", "throwaway-password-1")
            .withEnv("DOCKER_INFLUXDB_INIT_ORG", "plant")
            .withEnv("DOCKER_INFLUXDB_INIT_BUCKET", "sensors")
            .withEnv("DOCKER_INFLUXDB_INIT_ADMIN_TOKEN", "starter-throwaway-token-0123456789")
            .withTmpFs(Map.of("/var/lib/influxdb2", "rw"))
            .withExposedPorts(8086)
            .waitingFor(Wait.forHttp("/health").forPort(8086).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void influxUrl(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.influxdb.connections.default.url",
                () -> "http://" + influx.getHost() + ":" + influx.getMappedPort(8086));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Test
    void connectorsRunInTheSpringBootEngine() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey("starter-write");

        assertThat(instance.isEnded()).isTrue();
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("written")
                        .singleResult()
                        .getValue())
                .isEqualTo(1);
        assertThat(historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(instance.getId())
                        .variableName("found")
                        .singleResult()
                        .getValue())
                .isEqualTo(1);
    }
}
