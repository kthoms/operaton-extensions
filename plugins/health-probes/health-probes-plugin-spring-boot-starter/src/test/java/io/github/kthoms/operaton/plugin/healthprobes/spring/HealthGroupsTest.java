/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.healthprobes.HealthProbesPlugin;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.ProcessEngineImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobExecutor;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.test.context.SpringBootTest;

/** A Spring Boot application with an embedded engine: the liveness and readiness groups of the Actuator health endpoint. */
@SpringBootTest(
        classes = HealthGroupsTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:health-groups;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.extensions.plugin.health-probes.required-process-definition-keys=health-groups-process",
            "operaton.extensions.plugin.health-probes.cache-ttl=0s",
            "management.endpoint.health.show-details=always"
        })
class HealthGroupsTest {

    @SpringBootApplication
    static class App {}

    @Autowired
    HealthEndpoint health;

    @Autowired
    ProcessEngine engine;

    @Autowired
    HealthProbesPlugin plugin;

    private CompositeHealthDescriptor group(String name) {
        HealthDescriptor descriptor = health.healthForPath(name);
        assertThat(descriptor).as("group " + name).isInstanceOf(CompositeHealthDescriptor.class);
        return (CompositeHealthDescriptor) descriptor;
    }

    @Test
    void livenessAndReadinessGroupsContainTheConfiguredChecks() {
        // The auto-deployment of the application did not deploy the required process definition: readiness fails
        // while liveness, which does not include the deployments check, is up.
        CompositeHealthDescriptor liveness = group("liveness");
        CompositeHealthDescriptor readiness = group("readiness");

        assertThat(liveness.getComponents()).containsOnlyKeys("livenessState", "operatonJobExecutor");
        assertThat(liveness.getStatus().getCode()).isEqualTo("UP");
        assertThat(readiness.getComponents())
                .containsOnlyKeys("readinessState", "operatonJobExecutor", "operatonDatabase", "operatonDeployments");
        assertThat(readiness.getStatus().getCode()).isEqualTo("DOWN");
        assertThat(readiness
                        .getComponents()
                        .get("operatonDeployments")
                        .getStatus()
                        .getCode())
                .isEqualTo("DOWN");
        assertThat(readiness.getComponents().get("operatonDatabase").getStatus().getCode())
                .isEqualTo("UP");
    }

    @Test
    void readinessBecomesUpOnceTheDeploymentIsLoaded() {
        var deployment = engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "health-groups-process.bpmn",
                        Bpmn.createExecutableProcess("health-groups-process")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .endEvent()
                                .done())
                .deploy();
        try {
            assertThat(group("readiness").getStatus().getCode()).isEqualTo("UP");
        } finally {
            engine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    @Test
    void theOverallHealthContainsEveryCheckAndTheFailedJobsCheck() {
        CompositeHealthDescriptor overall = (CompositeHealthDescriptor) health.health();

        assertThat(overall.getComponents())
                .containsKeys("operatonJobExecutor", "operatonDatabase", "operatonDeployments", "operatonFailedJobs");
        assertThat(overall.getComponents().get("operatonFailedJobs").getStatus().getCode())
                .isEqualTo("UP");
    }

    @Test
    void aStoppedJobExecutorTakesBothGroupsDown() {
        JobExecutor executor =
                ((ProcessEngineImpl) engine).getProcessEngineConfiguration().getJobExecutor();
        assertThat(plugin.isEngineStarted()).isTrue();
        assertThat(group("liveness").getStatus().getCode()).isEqualTo("UP");
        executor.shutdown();
        try {
            assertThat(group("liveness").getStatus().getCode()).isEqualTo("DOWN");
            assertThat(group("readiness").getStatus().getCode()).isEqualTo("DOWN");
            assertThat(group("readiness")
                            .getComponents()
                            .get("operatonJobExecutor")
                            .getStatus()
                            .getCode())
                    .isEqualTo("DOWN");
        } finally {
            executor.start();
        }
        assertThat(group("liveness").getStatus().getCode()).isEqualTo("UP");
    }
}
