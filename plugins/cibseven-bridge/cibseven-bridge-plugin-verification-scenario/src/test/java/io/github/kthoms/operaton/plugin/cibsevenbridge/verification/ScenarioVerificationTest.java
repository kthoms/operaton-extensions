/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.test.Deployment;
import org.cibseven.bpm.engine.test.junit5.ProcessEngineExtension;
import org.cibseven.community.scenario.ProcessScenario;
import org.cibseven.community.scenario.Scenario;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The released CIB seven platform-scenario runner (2.0.0) on an Operaton engine: a scenario mock drives a user task
 * and a timer, as the extension's README does it, with CIB seven's JUnit 5 test extension and {@code @Deployment}.
 */
@ExtendWith(ProcessEngineExtension.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ScenarioVerificationTest {

    private static final Instant START = Instant.parse("2026-01-15T10:00:00Z");

    @Test
    @Order(1)
    @Deployment(resources = "scenario-process.bpmn")
    void scenarioDrivesUserTaskAndTimer() {
        // the scenario runner starts its own clock at the current time and moves it to the due date of the timer job
        ClockUtil.setCurrentTime(Date.from(START));
        List<Date> clockAtTask = new ArrayList<>();
        List<Date> clockAtTimer = new ArrayList<>();
        List<Date> clockAtEnd = new ArrayList<>();
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("approve")).thenReturn(task -> {
            clockAtTask.add(ClockUtil.getCurrentTime());
            task.complete();
        });
        when(scenario.waitsAtTimerIntermediateEvent("wait"))
                .thenReturn(instance -> clockAtTimer.add(ClockUtil.getCurrentTime()));
        doAnswer(call -> clockAtEnd.add(ClockUtil.getCurrentTime()))
                .when(scenario)
                .hasFinished("end");

        Scenario.run(scenario).startByKey("scenarioProcess").execute();

        verify(scenario, times(1)).hasFinished("end");
        assertThat(clockAtTask).hasSize(1);
        Date start = clockAtTask.get(0);
        assertThat(clockAtTimer).containsExactly(start);
        assertThat(clockAtEnd)
                .containsExactly(new Date(start.getTime() + Duration.ofDays(1).toMillis()));
        // the scenario resets the clock when it is done
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    /**
     * The first of an ordered pair: the scenario fails, and the test then leaves a fixed clock behind, with no reset of
     * its own (no {@code @AfterEach}). The reset that the next test sees is the extension's.
     */
    @Test
    @Order(2)
    @Deployment(resources = "scenario-process.bpmn")
    void clockResetAfterTestEvenWhenScenarioFails() {
        List<Date> clockAtFailure = new ArrayList<>();
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("approve")).thenReturn(task -> task.complete());
        when(scenario.waitsAtTimerIntermediateEvent("wait")).thenReturn(instance -> {
            clockAtFailure.add(ClockUtil.getCurrentTime());
            throw new IllegalStateException("the scenario fails at the timer");
        });

        assertThatThrownBy(() ->
                        Scenario.run(scenario).startByKey("scenarioProcess").execute())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("the scenario fails at the timer");
        assertThat(clockAtFailure).hasSize(1);

        // the test leaves a fixed clock behind, as a test that sets the time for its assertions does
        ClockUtil.setCurrentTime(Date.from(START));
        assertThat(ClockUtil.getCurrentTime()).isEqualTo(Date.from(START));
        assertThat(org.operaton.bpm.engine.impl.util.ClockUtil.getCurrentTime()).isEqualTo(Date.from(START));
    }

    /** The second of the pair: nothing of the fixed clock of the previous test is left. */
    @Test
    @Order(3)
    void clockIsBackToNowInTheTestAfterAFailedScenario() {
        assertThat(ClockUtil.getCurrentTime()).isNotEqualTo(Date.from(START));
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
        assertThat(org.operaton.bpm.engine.impl.util.ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }
}
