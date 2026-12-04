/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.scenariotesting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Timers, deferred actions and the simulated clock. */
class TimerScenarioTest extends ScenarioFixtures {

    private static BpmnModelInstance cooldown() {
        return Bpmn.createExecutableProcess("cooldown")
                .startEvent("start")
                .intermediateCatchEvent("wait")
                .timerWithDuration("PT2H")
                .endEvent("after")
                .done();
    }

    /** A user task that escalates when nobody completes it within one hour. */
    private static BpmnModelInstance escalating() {
        return Bpmn.createExecutableProcess("escalating")
                .startEvent()
                .userTask("approve")
                .endEvent("approved")
                .moveToActivity("approve")
                .boundaryEvent("tooSlow")
                .timerWithDuration("PT1H")
                .endEvent("escalated")
                .done();
    }

    @Test
    void timerFiresAtItsDueDateOnTheSimulatedClockWithoutWaiting() {
        deploy(cooldown());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtTimerIntermediateEvent("wait")).thenReturn(timer -> {});
        List<Date> clock = new ArrayList<>();
        doAnswer(call -> clock.add(ClockUtil.getCurrentTime())).when(scenario).hasStarted("start");
        doAnswer(call -> clock.add(ClockUtil.getCurrentTime())).when(scenario).hasStarted("after");
        long wallClockStart = System.currentTimeMillis();

        Scenario run = Scenario.run(scenario).startByKey("cooldown").execute();

        assertThat(Duration.ofMillis(clock.get(1).getTime() - clock.get(0).getTime()))
                .isEqualTo(Duration.ofHours(2));
        assertThat(System.currentTimeMillis() - wallClockStart)
                .isLessThan(Duration.ofMinutes(1).toMillis());
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void clockIsBackToTheRealTimeAfterTheRun() {
        deploy(cooldown());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtTimerIntermediateEvent("wait")).thenReturn(timer -> {});

        Scenario.run(scenario).startByKey("cooldown").execute();

        assertThat(ClockUtil.getCurrentTime().getTime())
                .isCloseTo(System.currentTimeMillis(), org.assertj.core.data.Offset.offset(60_000L));
    }

    @Test
    void deferredActionBeforeTheTimeoutCompletesTheTask() {
        deploy(escalating());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("approve")).thenReturn(task -> task.defer("PT30M", task::complete));

        Scenario run = Scenario.run(scenario).startByKey("escalating").execute();

        verify(scenario).hasCompleted("approved");
        verify(scenario, never()).hasStarted("escalated");
        assertThat(isEnded(run.instance(scenario).getId())).isTrue();
    }

    @Test
    void timeoutBeatsADeferredActionThatIsDueLaterAndTheActionNeverRuns() {
        deploy(escalating());
        ProcessScenario scenario = mock(ProcessScenario.class);
        AtomicBoolean lateActionRan = new AtomicBoolean();
        when(scenario.waitsAtUserTask("approve"))
                .thenReturn(task -> task.defer("PT90M", () -> lateActionRan.set(true)));

        Scenario.run(scenario).startByKey("escalating").execute();

        verify(scenario).hasCanceled("approve");
        verify(scenario).hasCompleted("escalated");
        verify(scenario, never()).hasStarted("approved");
        assertThat(lateActionRan).isFalse();
    }

    @Test
    void deferredActionsRunInOrderOfTheirDueTimeNotOfTheirRegistration() {
        deploy(Bpmn.createExecutableProcess("slow-task")
                .startEvent()
                .userTask("work")
                .endEvent()
                .done());
        ProcessScenario scenario = mock(ProcessScenario.class);
        List<String> order = new ArrayList<>();
        List<Date> times = new ArrayList<>();
        when(scenario.waitsAtUserTask("work")).thenReturn(task -> {
            task.defer("PT10M", () -> {
                order.add("late");
                times.add(ClockUtil.getCurrentTime());
                task.complete();
            });
            task.defer("PT5M", () -> {
                order.add("early");
                times.add(ClockUtil.getCurrentTime());
            });
        });

        Scenario.run(scenario).startByKey("slow-task").execute();

        assertThat(order).containsExactly("early", "late");
        assertThat(Duration.ofMillis(times.get(1).getTime() - times.get(0).getTime()))
                .isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void unattendedTimerOnAUserTaskFiresWhenTheActionDoesNothing() {
        deploy(escalating());
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("approve")).thenReturn(task -> {});

        Scenario.run(scenario).startByKey("escalating").execute();

        verify(scenario).hasCompleted("escalated");
        verify(scenario, never()).hasStarted("approved");
    }
}
