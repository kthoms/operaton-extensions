/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.cloud.NoCredentials;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryOptions;
import com.google.cloud.bigquery.FieldValueList;
import com.google.cloud.bigquery.QueryJobConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.Job;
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

/**
 * Runs the month-end report end to end against PostgreSQL (the engine) and the BigQuery emulator. The job executor is
 * off: the test runs the jobs itself, once, as the job executor would.
 */
@SpringBootTest(properties = "operaton.bpm.job-execution.enabled=false")
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            // the data directory in memory: the image declares it a volume, which would stay behind after the test
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Container
    static GenericContainer<?> emulator = new GenericContainer<>("ghcr.io/goccy/bigquery-emulator:0.6.6")
            .withCommand("--project=example-project")
            .withExposedPorts(9050)
            .waitingFor(Wait.forLogMessage(".*REST server listening.*", 1));

    @DynamicPropertySource
    static void emulatorEndpoint(DynamicPropertyRegistry registry) {
        registry.add(
                "operaton.extensions.connector.bigquery.connections.reporting.endpoint",
                () -> "http://" + emulator.getHost() + ":" + emulator.getMappedPort(9050));
    }

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    HistoryService historyService;

    @Autowired
    ManagementService managementService;

    private static BigQuery bigquery() {
        return BigQueryOptions.newBuilder()
                .setProjectId("example-project")
                .setHost("http://" + emulator.getHost() + ":" + emulator.getMappedPort(9050))
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
    }

    private static List<String> auditRows(String month) throws InterruptedException {
        List<String> rows = new ArrayList<>();
        for (FieldValueList row : bigquery()
                .query(QueryJobConfiguration.of("SELECT month, CAST(total AS STRING), orders FROM sales.audit"
                        + " WHERE month = '" + month + "'"))
                .iterateAll()) {
            rows.add(row.get(0).getStringValue() + "|" + row.get(1).getStringValue() + "|"
                    + row.get(2).getStringValue());
        }
        return rows;
    }

    private void runNextJob(ProcessInstance instance) {
        Job job = managementService
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        managementService.executeJob(job.getId());
    }

    @Test
    void theReportOfJanuaryIsRecordedInTheAuditTable() throws Exception {
        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("month-end-report", Map.of("month", "2026-01"));

        runNextJob(instance); // the query
        runNextJob(instance); // the insert

        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(auditRows("2026-01")).containsExactly("2026-01|115.49|3");
    }

    @Test
    void aFailedInsertShowsUpAsAFailedJobAndWritesNothing() throws Exception {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "month-end-report", Map.of("month", "2026-02", "auditTable", "no_such_table"));

        runNextJob(instance); // the query succeeds
        Job insert = managementService
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        assertThatThrownBy(() -> managementService.executeJob(insert.getId()))
                .hasMessageContaining("insert into sales.no_such_table failed");

        assertThat(managementService
                        .createJobQuery()
                        .jobId(insert.getId())
                        .singleResult()
                        .getRetries())
                .isEqualTo(insert.getRetries() - 1);
        assertThat(auditRows("2026-02")).isEmpty();
    }
}
