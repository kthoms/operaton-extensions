/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Runs the machine-check process end to end: PostgreSQL for the engine, a real InfluxDB 2.7 for the sensor data. */
@SpringBootTest
@Testcontainers
class ExampleApplicationIT {

    private static final String TOKEN = "example-throwaway-token-0123456789";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> influx = new GenericContainer<>("influxdb:2.7.12")
            .withEnv("DOCKER_INFLUXDB_INIT_MODE", "setup")
            .withEnv("DOCKER_INFLUXDB_INIT_USERNAME", "operaton")
            .withEnv("DOCKER_INFLUXDB_INIT_PASSWORD", "operaton-throwaway")
            .withEnv("DOCKER_INFLUXDB_INIT_ORG", "plant")
            .withEnv("DOCKER_INFLUXDB_INIT_BUCKET", "sensors")
            .withEnv("DOCKER_INFLUXDB_INIT_ADMIN_TOKEN", TOKEN)
            .withTmpFs(Map.of("/var/lib/influxdb2", "rw"))
            .withExposedPorts(8086)
            .waitingFor(Wait.forHttp("/health").forPort(8086).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void influxdb(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.influxdb.connections.default.url",
                () -> "http://" + influx.getHost() + ":" + influx.getMappedPort(8086));
        registry.add("operaton.extensions.connector.influxdb.connections.default.token", () -> TOKEN);
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    private static String influxApi(String path, String body, String contentType)
            throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://" + influx.getHost() + ":" + influx.getMappedPort(8086) + path))
                .header("Authorization", "Token " + TOKEN)
                .header("Content-Type", contentType)
                .header("Accept", "application/csv")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isBetween(200, 299);
        return response.body();
    }

    private static void reading(String machine, double celsius, int minutesAgo) throws Exception {
        long seconds = Instant.now().minusSeconds(minutesAgo * 60L).getEpochSecond();
        influxApi(
                "/api/v2/write?org=plant&bucket=sensors&precision=s",
                "temperature,machine=%s celsius=%s %d".formatted(machine, celsius, seconds),
                "text/plain; charset=utf-8");
    }

    @BeforeAll
    static void readings() throws Exception {
        reading("press-1", 71.0, 30);
        reading("press-1", 79.0, 10);
        reading("press-2", 40.0, 20);
        reading("press-2", 42.0, 5);
        // an old reading outside the last hour must not count
        reading("press-3", 99.0, 180);
    }

    private String endEvent(ProcessInstance instance) {
        return historyService
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .filter(id -> id.equals("markerWritten") || id.equals("withinLimits") || id.equals("noReadings"))
                .findFirst()
                .orElseThrow();
    }

    private ProcessInstance check(String machine, double threshold, Instant checkedAt) {
        return runtimeService.startProcessInstanceByKey(
                "machine-check", Map.of("machine", machine, "threshold", threshold, "checkedAt", checkedAt.toString()));
    }

    @Test
    void aMachineAboveTheThresholdGetsAMaintenanceMarker() throws Exception {
        // the connector's default precision is milliseconds and refuses finer timestamps instead of truncating them
        Instant checkedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS);

        ProcessInstance instance = check("press-1", 70.0, checkedAt);

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("markerWritten");
        String marker = influxApi(
                "/api/v2/query?org=plant",
                "from(bucket: \"sensors\") |> range(start: -2h) |> filter(fn: (r) => r._measurement == \"maintenance_marker\" and r.machine == \"press-1\")",
                "application/vnd.flux");
        assertThat(marker).contains("mean_celsius", "threshold_celsius", "75");
    }

    @Test
    void aMachineWithinTheThresholdIsLeftAlone() {
        ProcessInstance instance = check("press-2", 70.0, Instant.now().truncatedTo(ChronoUnit.MILLIS));

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("withinLimits");
    }

    @Test
    void aMachineWithoutReadingsInTheLastHourEndsWithNoReadings() {
        ProcessInstance instance = check("press-3", 70.0, Instant.now().truncatedTo(ChronoUnit.MILLIS));

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("noReadings");
    }

    @Test
    void aHostileMachineNameIsJustAMachineWithoutReadings() {
        ProcessInstance instance =
                check("x\") |> yield(name: \"hacked\") //", 70.0, Instant.now().truncatedTo(ChronoUnit.MILLIS));

        assertThat(instance.isEnded()).isTrue();
        assertThat(endEvent(instance)).isEqualTo("noReadings");
    }

    @Test
    void aMissingMachineVariableFailsTheStartAndLeavesNoInstanceBehind() {
        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey("machine-check", Map.of("threshold", 70.0)))
                .hasMessageContaining("machine");

        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processDefinitionKey("machine-check")
                        .active()
                        .count())
                .isZero();
    }
}
