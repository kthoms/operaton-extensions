/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Date;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.util.ClockUtil;
import org.finos.fluxnova.bpm.engine.test.Deployment;
import org.finos.fluxnova.bpm.engine.test.junit5.ProcessEngineExtension;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * Fluxnova 7's JUnit 5 {@code ProcessEngineExtension} on an Operaton engine: the engine comes from
 * {@code fluxnova.cfg.xml} with the bridge plugin added, {@code @Deployment} is deployed for the test and deleted after
 * it, the clock is reset, and the engine is injected as a parameter and as a field.
 */
@ExtendWith(ProcessEngineExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ProcessEngineExtensionTest {

    private static final Date FIXED = new Date(1_773_000_000_000L);

    ProcessEngine injectedField;

    @Test
    @Order(1)
    @Deployment(resources = "extension-process.bpmn")
    void deploysTheAnnotatedResourceAndInjectsTheEngine(ProcessEngine engine) {
        assertThat(injectedField).isSameAs(engine);
        assertThat(engine.getName()).isEqualTo("fluxnova-bridge-test-support");
        assertThat(engine.getRepositoryService()
                        .createProcessDefinitionQuery()
                        .processDefinitionKey("extensionProcess")
                        .count())
                .isEqualTo(1);
        assertThat(engine.getRepositoryService().createDeploymentQuery().count())
                .isEqualTo(1);

        ClockUtil.setCurrentTime(FIXED);
        assertThat(ClockUtil.getCurrentTime()).isEqualTo(FIXED);
        String id = engine.getRuntimeService()
                .startProcessInstanceByKey("extensionProcess")
                .getId();
        assertThat(engine.getRuntimeService().getActiveActivityIds(id)).containsExactly("approve");
    }

    @Test
    @Order(2)
    void afterwardsTheDeploymentIsGoneAndTheClockIsReset(ProcessEngine engine) {
        assertThat(engine.getRepositoryService().createDeploymentQuery().count())
                .isZero();
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .count())
                .isZero();
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    /**
     * A class-level {@code @Deployment} without resources names the resource after the class:
     * {@code <package>/<Class>.bpmn20.xml} (a method-level one adds the method: {@code <Class>.<method>.bpmn20.xml}).
     */
    @Nested
    @Deployment
    class ClassLevel {
        @Test
        void classDefaultResourceIsDeployed(ProcessEngine engine) {
            assertThat(engine.getRepositoryService()
                            .createProcessDefinitionQuery()
                            .processDefinitionKey("classLevelProcess")
                            .count())
                    .isEqualTo(1);
        }
    }

    @AfterAll
    static void engineStaysInTheRegistry() {
        // the engine is built once and stays in the ProcessEngines registry for the JVM: the extension never closes it
        assertThat(org.operaton.bpm.engine.ProcessEngines.getProcessEngine("fluxnova-bridge-test-support"))
                .isNotNull();
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }
}
