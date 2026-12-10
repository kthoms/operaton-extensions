/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.processmigration.InstanceReport.Status;
import io.github.kthoms.operaton.plugin.processmigration.MigrationFailedException;
import io.github.kthoms.operaton.plugin.processmigration.MigrationReport;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.task.Task;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The release night against PostgreSQL: version 1 runs with orders in flight, version 2 is deployed, the
 * dry run reports, the migration moves the orders and they run on in version 2.
 */
@SpringBootTest(properties = "example.auto-run=false")
@Testcontainers
class ExampleApplicationIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    OrderProcessReleases releases;

    @Autowired
    OrderMigration migration;

    @Autowired
    RepositoryService repositoryService;

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    /** Each test starts from version 1 again: delete every deployment with its instances and history. */
    @AfterEach
    void removeDeployments() {
        repositoryService
                .createDeploymentQuery()
                .list()
                .forEach(d -> repositoryService.deleteDeployment(d.getId(), true));
    }

    @Test
    void ordersInFlightMoveToVersion2AndRunOn() {
        releases.deploy(1);
        String alice = releases.startOrder("alice", "12.50");
        String bob = releases.startOrder("bob", "99.00");
        releases.deploy(2);

        MigrationReport dryRun = migration.dryRun();

        assertThat(dryRun.count(Status.WOULD_MIGRATE)).isEqualTo(2);
        assertThat(dryRun.hasFailures()).isFalse();
        assertThat(versionOf(alice)).isEqualTo(1);
        assertThat(runtimeService.getVariable(alice, "amount")).isEqualTo("12.50");

        MigrationReport report = migration.migrate();

        assertThat(report.count(Status.MIGRATED)).isEqualTo(2);
        assertThat(versionOf(alice)).isEqualTo(2);
        assertThat(versionOf(bob)).isEqualTo(2);
        assertThat(runtimeService.getVariable(alice, "totalAmount")).isEqualTo(12.5);
        assertThat(runtimeService.getVariable(alice, "amount")).isNull();
        assertThat(runtimeService.getVariable(alice, "legacyFlag")).isNull();
        assertThat(runtimeService.getVariable(alice, "currency")).isEqualTo("EUR");
        assertThat(runtimeService.getVariable(alice, "customer")).isEqualTo("alice");

        completeTask(alice, "approve-order");
        assertThat(currentTask(alice).getTaskDefinitionKey()).isEqualTo("prepare-shipment");
        completeTask(alice, "prepare-shipment");
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(alice)
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void anOrderThatCannotBeConvertedIsReportedAndStopsTheMigrationUntilItIsFixed() {
        releases.deploy(1);
        String good = releases.startOrder("dave", "10");
        String bad = releases.startOrder("erin", "twelve");
        releases.deploy(2);

        MigrationReport dryRun = migration.dryRun();
        assertThat(dryRun.hasFailures()).isTrue();
        assertThat(dryRun.instances())
                .filteredOn(i -> i.status() == Status.FAILED)
                .extracting(i -> i.processInstanceId())
                .containsExactly(bad);

        assertThatThrownBy(migration::migrate)
                .isInstanceOf(MigrationFailedException.class)
                .hasMessageContaining(bad)
                .hasMessageContaining("NumberFormatException");
        assertThat(versionOf(bad)).isEqualTo(1);

        runtimeService.setVariable(bad, "amount", "12");
        MigrationReport report = migration.migrate();

        assertThat(report.hasFailures()).isFalse();
        assertThat(versionOf(bad)).isEqualTo(2);
        assertThat(versionOf(good)).isEqualTo(2);
        assertThat(runtimeService.getVariable(bad, "totalAmount")).isEqualTo(12.0);
    }

    private int versionOf(String processInstanceId) {
        String definitionId = runtimeService
                .createProcessInstanceQuery()
                .processInstanceId(processInstanceId)
                .singleResult()
                .getProcessDefinitionId();
        return Integer.parseInt(
                repositoryService.getProcessDefinition(definitionId).getVersionTag());
    }

    private Task currentTask(String processInstanceId) {
        List<Task> tasks = taskService
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .list();
        assertThat(tasks).hasSize(1);
        return tasks.get(0);
    }

    private void completeTask(String processInstanceId, String taskDefinitionKey) {
        Task task = currentTask(processInstanceId);
        assertThat(task.getTaskDefinitionKey()).isEqualTo(taskDefinitionKey);
        taskService.complete(task.getId());
    }
}
