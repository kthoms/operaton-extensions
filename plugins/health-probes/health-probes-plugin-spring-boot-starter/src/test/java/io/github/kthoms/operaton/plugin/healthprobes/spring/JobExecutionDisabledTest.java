/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.actuate.endpoint.CompositeHealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.test.context.SpringBootTest;

/** A node with job execution disabled never reports DOWN for the job executor, so it is neither unready nor restarted. */
@SpringBootTest(
        classes = JobExecutionDisabledTest.App.class,
        properties = {
            "spring.datasource.url=jdbc:h2:mem:health-no-jobs;DB_CLOSE_DELAY=-1",
            "operaton.bpm.database.schema-update=true",
            "operaton.bpm.job-execution.enabled=false",
            "management.endpoint.health.show-details=always"
        })
class JobExecutionDisabledTest {

    @SpringBootApplication
    static class App {}

    @Autowired
    HealthEndpoint health;

    @Test
    void livenessAndReadinessAreUp() {
        CompositeHealthDescriptor liveness = (CompositeHealthDescriptor) health.healthForPath("liveness");
        CompositeHealthDescriptor readiness = (CompositeHealthDescriptor) health.healthForPath("readiness");

        assertThat(liveness.getStatus().getCode()).isEqualTo("UP");
        assertThat(readiness.getStatus().getCode()).isEqualTo("UP");
        assertThat(liveness.getComponents()
                        .get("operatonJobExecutor")
                        .getStatus()
                        .getCode())
                .isEqualTo("UP");
    }
}
