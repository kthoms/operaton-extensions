/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import com.tngtech.jgiven.annotation.ScenarioState;
import com.tngtech.jgiven.junit5.ScenarioTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.test.Deployment;
import org.cibseven.bpm.engine.test.junit5.ProcessEngineExtension;
import org.cibseven.bpm.engine.variable.Variables;
import org.cibseven.community.bpm.extension.jgiven.DefaultInstanceSupplier;
import org.cibseven.community.bpm.extension.jgiven.ProcessStage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The released CIB seven bpm-jgiven (2.2.0) on an Operaton engine: JGiven given/when/then stages extending its
 * {@code ProcessStage}, which asserts through CIB seven's process assertions, completes tasks and executes timers.
 */
@Deployment(resources = "scenario-process.bpmn")
class JGivenVerificationTest
        extends ScenarioTest<JGivenVerificationTest.Stage, JGivenVerificationTest.Stage, JGivenVerificationTest.Stage> {

    private static final Instant START = Instant.parse("2026-01-15T10:00:00Z");

    @RegisterExtension
    ProcessEngineExtension extension = ProcessEngineExtension.builder().build();

    // JGiven reads the state when the test instance is created: the engine is there with the extension
    @ScenarioState
    ProcessEngine camunda = extension.getProcessEngine();

    @BeforeEach
    void fixedClock() {
        ClockUtil.setCurrentTime(Date.from(START));
    }

    @AfterEach
    void resetClock() {
        ClockUtil.reset();
    }

    @Test
    void givenWhenThenStagesPass() {
        Date due = Date.from(START.plus(Duration.ofDays(1)));

        given().process_is_deployed("scenarioProcess")
                .and()
                .using_process_instance_starter(
                        () -> camunda.getRuntimeService().startProcessInstanceByKey("scenarioProcess"))
                .and()
                .using_process_instance_supplier(DefaultInstanceSupplier::new)
                .and()
                .process_is_started();
        when().process_waits_in("approve")
                .and()
                .task_is_completed_with_variables(Variables.createVariables().putValue("approved", true));
        then().variable_is_set("approved", true)
                .and()
                .timer_is_waiting_until("wait", due)
                .and()
                .time_passes("wait", due)
                .and()
                .process_is_finished("end");
    }

    /** The stage of a user's test: the library's steps over the default instance supplier. */
    public static class Stage extends ProcessStage<Stage, DefaultInstanceSupplier> {}
}
