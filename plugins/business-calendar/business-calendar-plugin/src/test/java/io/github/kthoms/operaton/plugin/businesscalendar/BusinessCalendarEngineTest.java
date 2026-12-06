/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import static io.github.kthoms.operaton.plugin.businesscalendar.Calendars.local;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.builder.ProcessBuilder;

/**
 * Due dates and timers of a real engine with the plugin applied and {@code office} as the default calendar (Mon-Fri
 * 08:00-12:00 and 13:00-17:00; holidays 24 Dec 2026, 25 Dec, Easter Monday, 13 Mar 2026 and every 16 Mar from the
 * calendar file). The clock is fixed to Friday 2026-03-06 16:00 Berlin unless a test says otherwise; the job executor
 * is off, a test moves the clock to the computed instant and executes the job.
 */
class BusinessCalendarEngineTest {

    static final BusinessCalendarPlugin PLUGIN = new BusinessCalendarPlugin();

    static {
        PLUGIN.setDefaultCalendar("office");
        PLUGIN.setCalendarsLines("""
                office.time-zone=Europe/Berlin
                office.working-hours.MON-FRI=08:00-12:00,13:00-17:00
                office.holidays=2026-12-24,12-25,easter+1
                office.holiday-files=classpath:/company-closures.ics
                night.time-zone=Europe/Berlin
                night.working-hours.MON-SUN=01:00-04:00
                """);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(PLUGIN))
            .closeEngineAfterAllTests()
            .build();

    ProcessEngine processEngine;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
        EngineFixtures.clockAt("2026-03-06T16:00");
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        EngineFixtures.cleanUp(processEngine);
    }

    private String start(String key) {
        return processEngine.getRuntimeService().startProcessInstanceByKey(key).getId();
    }

    private Task task(String instanceId, String definitionKey) {
        return processEngine
                .getTaskService()
                .createTaskQuery()
                .processInstanceId(instanceId)
                .taskDefinitionKey(definitionKey)
                .singleResult();
    }

    @Test
    void taskDueAndFollowUpDatesCountWorkingTime() {
        EngineFixtures.deploy(processEngine, "due", EngineFixtures.userTask("due", "PT8H", "PT1H"));

        Task task = task(start("due"), "work");

        // Friday 16:00: 1h until 17:00, then Monday 08:00-12:00 (4h) and 13:00-16:00 (3h)
        assertThat(local(task.getDueDate().toInstant())).isEqualTo("2026-03-09T16:00");
        assertThat(local(task.getFollowUpDate().toInstant())).isEqualTo("2026-03-06T17:00");
    }

    @Test
    void anExpressionMaySelectTheCalendarAndGiveWorkingDays() {
        EngineFixtures.deploy(
                processEngine, "dueExpression", EngineFixtures.userTask("dueExpression", "${deadline}", "@none:PT1H"));

        String instanceId = processEngine
                .getRuntimeService()
                .startProcessInstanceByKey("dueExpression", Map.of("deadline", "@office:P1D"))
                .getId();
        Task task = task(instanceId, "work");

        assertThat(local(task.getDueDate().toInstant())).isEqualTo("2026-03-09T16:00");
        assertThat(local(task.getFollowUpDate().toInstant())).as("wall clock").isEqualTo("2026-03-06T17:00");
    }

    @Test
    void aCompositeExpressionMayBuildTheSelector() {
        EngineFixtures.deploy(
                processEngine, "composite", EngineFixtures.userTask("composite", "${calendarRef}:P1D", "@none:PT1H"));

        String instanceId = processEngine
                .getRuntimeService()
                .startProcessInstanceByKey("composite", Map.of("calendarRef", "@office"))
                .getId();

        assertThat(local(task(instanceId, "work").getDueDate().toInstant())).isEqualTo("2026-03-09T16:00");
    }

    @Test
    void aTaskListenerTimeoutIsScheduledInWorkingTime() {
        EngineFixtures.deploy(
                processEngine,
                "timeout",
                Bpmn.createExecutableProcess("timeout")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("work")
                        .operatonTaskListenerExpressionTimeoutWithDuration("slow", "${true}", "PT4H")
                        .endEvent()
                        .done());

        Job timer = EngineFixtures.job(processEngine, start("timeout"));

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-09T11:00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-PT1H", "pt1h", "@office:-PT1H", "@office:pt1h", "tomorrow", "@night:P1.5D", "1H"})
    void aDurationThatIsNotSupportedFailsLoudlyInADueDateAndInATimer(String duration) {
        EngineFixtures.deploy(processEngine, "badDue", EngineFixtures.userTask("badDue", duration, "PT1H"));
        EngineFixtures.deploy(processEngine, "badTimer", EngineFixtures.intermediateTimer("badTimer", duration));

        for (String key : new String[] {"badDue", "badTimer"}) {
            assertThatThrownBy(() -> start(key))
                    .as(key + " with '" + duration + "'")
                    .isInstanceOf(BusinessCalendarException.class)
                    .hasMessageContaining("'" + duration + "'");
        }
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .as("nothing turned into a wall-clock deadline")
                .isZero();
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @ParameterizedTest(name = "clock {0}, {1} working time ends at {2}")
    @CsvSource({
        // the clocks go forward on 2026-03-29: that night has two working hours (01:00-04:00 local)
        "2026-03-28T22:00, PT3H, 2026-03-30T02:00+02:00[Europe/Berlin]",
        // the clocks go back on 2026-10-25: that night has four working hours
        "2026-10-25T00:30, PT5H, 2026-10-26T02:00+01:00[Europe/Berlin]",
        "2026-10-25T00:30, PT4H, 2026-10-25T04:00+01:00[Europe/Berlin]",
    })
    void aTimerAndADueDateAcrossADaylightSavingChangeFireAndFallDueAtTheComputedInstant(
            String clock, String duration, String expected) {
        EngineFixtures.deploy(
                processEngine,
                "dst",
                Bpmn.createExecutableProcess("dst")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("work")
                        .operatonDueDate("@night:" + duration)
                        .boundaryEvent("escalate")
                        .timerWithDuration("@night:" + duration)
                        .userTask("escalated")
                        .endEvent()
                        .done());
        EngineFixtures.clockAt(clock);
        String instanceId = start("dst");
        Instant due = ZonedDateTime.parse(expected).toInstant();

        assertThat(task(instanceId, "work").getDueDate().toInstant()).isEqualTo(due);
        Job timer = EngineFixtures.job(processEngine, instanceId);
        assertThat(timer.getDuedate().toInstant()).isEqualTo(due);
        ClockUtil.setCurrentTime(Date.from(due.minusMillis(1)));
        assertThat(EngineFixtures.executableJobs(processEngine, instanceId).count())
                .isZero();
        ClockUtil.setCurrentTime(Date.from(due));
        assertThat(EngineFixtures.executableJobs(processEngine, instanceId).count())
                .isEqualTo(1);
        processEngine.getManagementService().executeJob(timer.getId());

        assertThat(task(instanceId, "escalated")).isNotNull();
    }

    @Test
    void aTimerStartInAnEventSubprocessIsScheduledInWorkingTime() {
        ProcessBuilder process = Bpmn.createExecutableProcess("eventSub").operatonHistoryTimeToLive(1);
        process.startEvent().userTask("work").endEvent();
        process.eventSubProcess()
                .startEvent("lateStart")
                .interrupting(true)
                .timerWithDuration("PT4H")
                .userTask("late")
                .endEvent();
        EngineFixtures.deploy(processEngine, "eventSub", process.done());
        String instanceId = start("eventSub");

        Job timer = EngineFixtures.job(processEngine, instanceId);

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-09T11:00");
        ClockUtil.setCurrentTime(timer.getDuedate());
        processEngine.getManagementService().executeJob(timer.getId());
        assertThat(task(instanceId, "work")).as("interrupted").isNull();
        assertThat(task(instanceId, "late")).isNotNull();
    }

    @Test
    void aProcessVariableSelectsTheCalendarPerProcessInstance() {
        EngineFixtures.deploy(
                processEngine,
                "perProcess",
                EngineFixtures.userTask("perProcess", "${calendarPrefix}PT8H", "@none:PT1H"));
        EngineFixtures.deploy(
                processEngine,
                "perProcessTimer",
                EngineFixtures.intermediateTimer("perProcessTimer", "${calendarPrefix}PT8H"));

        // an empty prefix leaves the default calendar (office) in charge; the others select by name
        for (String[] row : new String[][] {
            {"", "2026-03-09T16:00"}, {"@night:", "2026-03-09T03:00"}, {"@none:", "2026-03-07T00:00"}
        }) {
            Map<String, Object> variables = Map.of("calendarPrefix", row[0]);
            String taskInstance = processEngine
                    .getRuntimeService()
                    .startProcessInstanceByKey("perProcess", variables)
                    .getId();
            String timerInstance = processEngine
                    .getRuntimeService()
                    .startProcessInstanceByKey("perProcessTimer", variables)
                    .getId();

            assertThat(local(task(taskInstance, "work").getDueDate().toInstant()))
                    .as("due date with prefix '%s'", row[0])
                    .isEqualTo(row[1]);
            assertThat(local(EngineFixtures.job(processEngine, timerInstance)
                            .getDuedate()
                            .toInstant()))
                    .as("timer with prefix '%s'", row[0])
                    .isEqualTo(row[1]);
        }
    }

    @Test
    void oneBadDefinitionRollsBackTheWholeDeployment() {
        assertThatThrownBy(() -> processEngine
                        .getRepositoryService()
                        .createDeployment()
                        .addModelInstance(
                                "good.bpmn",
                                Bpmn.createExecutableProcess("goodStart")
                                        .operatonHistoryTimeToLive(1)
                                        .startEvent()
                                        .timerWithDuration("PT4H")
                                        .endEvent()
                                        .done())
                        .addModelInstance(
                                "bad.bpmn",
                                Bpmn.createExecutableProcess("badStart")
                                        .operatonHistoryTimeToLive(1)
                                        .startEvent()
                                        .timerWithDuration("@suport:PT4H")
                                        .endEvent()
                                        .done())
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("unknown business calendar 'suport'");

        assertThat(processEngine
                        .getRepositoryService()
                        .createProcessDefinitionQuery()
                        .count())
                .isZero();
        assertThat(processEngine.getManagementService().createJobQuery().count())
                .isZero();
    }

    @Test
    void anAbsoluteDueDateIsLeftAlone() {
        EngineFixtures.deploy(
                processEngine,
                "dueAbsolute",
                EngineFixtures.userTask("dueAbsolute", "2026-03-07T10:00:00+01:00", "PT1H"));

        Task task = task(start("dueAbsolute"), "work");

        assertThat(local(task.getDueDate().toInstant())).isEqualTo("2026-03-07T10:00");
    }

    @Test
    void anIntermediateTimerFiresAtTheWorkingTimeInstant() {
        EngineFixtures.deploy(processEngine, "intermediate", EngineFixtures.intermediateTimer("intermediate", "PT4H"));
        String instanceId = start("intermediate");

        Job timer = EngineFixtures.job(processEngine, instanceId);

        // Friday 1h, Monday 08:00 + 3h
        Instant due = timer.getDuedate().toInstant();
        assertThat(local(due)).isEqualTo("2026-03-09T11:00");
        ClockUtil.setCurrentTime(Date.from(due.minusMillis(1)));
        assertThat(EngineFixtures.executableJobs(processEngine, instanceId).count())
                .isZero();
        assertThat(task(instanceId, "afterTimer")).isNull();

        ClockUtil.setCurrentTime(Date.from(due));
        assertThat(EngineFixtures.executableJobs(processEngine, instanceId).count())
                .isEqualTo(1);
        processEngine.getManagementService().executeJob(timer.getId());

        assertThat(task(instanceId, "afterTimer")).isNotNull();
    }

    @Test
    void aBoundaryTimerFiresAtTheWorkingTimeInstant() {
        EngineFixtures.deploy(processEngine, "boundary", EngineFixtures.boundaryTimer("boundary", "PT2H"));
        String instanceId = start("boundary");

        Job timer = EngineFixtures.job(processEngine, instanceId);

        // Friday 16:00 + 1h, Monday 08:00 + 1h
        Instant due = timer.getDuedate().toInstant();
        assertThat(local(due)).isEqualTo("2026-03-09T09:00");
        ClockUtil.setCurrentTime(Date.from(due.minusMillis(1)));
        assertThat(EngineFixtures.executableJobs(processEngine, instanceId).count())
                .isZero();
        ClockUtil.setCurrentTime(Date.from(due));
        processEngine.getManagementService().executeJob(timer.getId());

        assertThat(task(instanceId, "work")).as("interrupted").isNull();
        assertThat(task(instanceId, "escalated")).isNotNull();
    }

    @Test
    void aTimerDateWithADurationIsCountedInWorkingDays() {
        EngineFixtures.deploy(
                processEngine,
                "timerDate",
                Bpmn.createExecutableProcess("timerDate")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .intermediateCatchEvent("wait")
                        .timerWithDate("P1D")
                        .endEvent()
                        .done());

        Job timer = EngineFixtures.job(processEngine, start("timerDate"));

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-09T16:00");
    }

    @Test
    void aTimerStartEventIsScheduledInWorkingTimeAtDeployment() {
        EngineFixtures.deploy(
                processEngine,
                "startTimer",
                Bpmn.createExecutableProcess("startTimer")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .timerWithDuration("PT4H")
                        .userTask("work")
                        .endEvent()
                        .done());

        Job timer = processEngine
                .getManagementService()
                .createJobQuery()
                .processDefinitionKey("startTimer")
                .singleResult();

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-09T11:00");
    }

    @Test
    void holidaysAndClosuresFromTheCalendarFileAreSkipped() {
        EngineFixtures.deploy(processEngine, "closure", EngineFixtures.intermediateTimer("closure", "PT2H"));
        EngineFixtures.clockAt("2026-03-12T16:00");

        Job timer = EngineFixtures.job(processEngine, start("closure"));

        // Thursday 1h; Friday 13 March (company day) and Monday 16 March (founders day) are closed
        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-17T09:00");
    }

    @Test
    void noneKeepsAWallClockTimerEvenWithADefaultCalendar() {
        EngineFixtures.deploy(processEngine, "wallClock", EngineFixtures.intermediateTimer("wallClock", "@none:PT30S"));

        Job timer = EngineFixtures.job(processEngine, start("wallClock"));

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-06T16:00:30");
    }

    @Test
    void anotherCalendarCanBeSelectedPerElement() {
        EngineFixtures.deploy(processEngine, "nightly", EngineFixtures.intermediateTimer("nightly", "@night:PT90M"));

        Job timer = EngineFixtures.job(processEngine, start("nightly"));

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-07T02:30");
    }

    @Test
    void recalculatingTheDueDateUsesTheCreationTimeOrTheCurrentTime() {
        EngineFixtures.deploy(processEngine, "recalc", EngineFixtures.intermediateTimer("recalc", "PT4H"));
        Job timer = EngineFixtures.job(processEngine, start("recalc"));
        EngineFixtures.clockAt("2026-03-11T10:00");

        processEngine.getManagementService().recalculateJobDuedate(timer.getId(), true);
        assertThat(local(EngineFixtures.job(processEngine, timer.getProcessInstanceId())
                        .getDuedate()
                        .toInstant()))
                .as("based on the creation time Friday 16:00")
                .isEqualTo("2026-03-09T11:00");

        processEngine.getManagementService().recalculateJobDuedate(timer.getId(), false);
        assertThat(local(EngineFixtures.job(processEngine, timer.getProcessInstanceId())
                        .getDuedate()
                        .toInstant()))
                .as("based on the current time Wednesday 10:00: 2h before lunch, 2h after")
                .isEqualTo("2026-03-11T15:00");
    }

    @Test
    void cycleTimersStayWallClock() {
        EngineFixtures.deploy(
                processEngine,
                "cycle",
                Bpmn.createExecutableProcess("cycle")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("work")
                        .boundaryEvent("remind")
                        .cancelActivity(false)
                        .timerWithCycle("R2/PT1H")
                        .endEvent()
                        .done());

        Job timer = EngineFixtures.job(processEngine, start("cycle"));

        assertThat(local(timer.getDuedate().toInstant())).isEqualTo("2026-03-06T17:00");
    }

    @Test
    void aSelectorOnACycleTimerFailsTheStart() {
        EngineFixtures.deploy(
                processEngine,
                "cycleSelected",
                Bpmn.createExecutableProcess("cycleSelected")
                        .operatonHistoryTimeToLive(1)
                        .startEvent()
                        .userTask("work")
                        .boundaryEvent("remind")
                        .cancelActivity(false)
                        .timerWithCycle("@office:R2/PT1H")
                        .endEvent()
                        .done());

        assertThatThrownBy(() -> start("cycleSelected"))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("@office:R2/PT1H");
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .as("the start was rolled back")
                .isZero();
    }

    @Test
    void anUnknownCalendarInATimerFailsTheStartAndRollsBack() {
        EngineFixtures.deploy(processEngine, "unknown", EngineFixtures.intermediateTimer("unknown", "@suport:PT4H"));

        assertThatThrownBy(() -> start("unknown"))
                .isInstanceOf(BusinessCalendarException.class)
                .hasMessageContaining("unknown business calendar 'suport'")
                .hasMessageContaining("'@suport:PT4H'");
        assertThat(processEngine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    void anUnknownCalendarInADueDateFailsTheStart() {
        EngineFixtures.deploy(
                processEngine, "unknownDue", EngineFixtures.userTask("unknownDue", "@suport:PT4H", "PT1H"));

        assertThatThrownBy(() -> start("unknownDue"))
                .isInstanceOf(BusinessCalendarException.class)
                .hasMessageContaining("unknown business calendar 'suport'");
    }

    @Test
    void anUnknownCalendarInATimerStartEventFailsTheDeployment() {
        assertThatThrownBy(() -> EngineFixtures.deploy(
                        processEngine,
                        "unknownStart",
                        Bpmn.createExecutableProcess("unknownStart")
                                .operatonHistoryTimeToLive(1)
                                .startEvent()
                                .timerWithDuration("@suport:PT4H")
                                .endEvent()
                                .done()))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("unknown business calendar 'suport'");
    }

    @Test
    void delegatesAndTestsCanComputeTheSameDeadline() {
        WorkingCalendars calendars = WorkingCalendars.of(processEngine);

        assertThat(calendars.names()).containsExactlyInAnyOrder("office", "night");
        assertThat(local(calendars.defaultCalendar().orElseThrow().plus(Calendars.at("2026-03-06T16:00"), "PT8H")))
                .isEqualTo("2026-03-09T16:00");
        assertThat(PLUGIN.getCalendars()).isSameAs(calendars);
    }
}
