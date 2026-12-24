/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Bridge;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.cibseven.bpm.engine.impl.calendar.DurationHelper;
import org.cibseven.bpm.engine.impl.persistence.entity.JobEntity;
import org.cibseven.bpm.engine.impl.persistence.entity.TimerEntity;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.runtime.ActivityInstance;
import org.cibseven.bpm.engine.runtime.Job;
import org.cibseven.bpm.engine.runtime.TransitionInstance;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * The members platform-scenario and bpm-jgiven use of the engine internals: the clock, duration expressions and job
 * entities, and the arrays of engine objects (activity instances) that CIB seven's process assertions walk.
 */
class TestApiFacadesTest {

    private static final Instant FIXED = Instant.parse("2026-03-10T08:30:00Z");

    private static ProcessEngine engine;
    private static org.cibseven.bpm.engine.ProcessEngine foreign;

    @BeforeAll
    static void startEngine() {
        engine = BridgeEngines.withBridge("test-api", java.util.Map.of());
        BridgeEngines.deploy(engine, "jobs.bpmn", BridgeEngines.bpmn("""
                <process id="jobs" isExecutable="true">
                  <startEvent id="start"/>
                  <sequenceFlow id="f1" sourceRef="start" targetRef="work"/>
                  <serviceTask id="work" camunda:asyncBefore="true" camunda:expression="${true}"/>
                  <sequenceFlow id="f2" sourceRef="work" targetRef="wait"/>
                  <intermediateCatchEvent id="wait">
                    <timerEventDefinition><timeDuration>P1D</timeDuration></timerEventDefinition>
                  </intermediateCatchEvent>
                  <sequenceFlow id="f3" sourceRef="wait" targetRef="review"/>
                  <userTask id="review"/>
                </process>
                """));
        foreign = Bridge.toForeign(engine, org.cibseven.bpm.engine.ProcessEngine.class);
    }

    @AfterAll
    static void closeEngine() {
        engine.close();
    }

    @AfterEach
    void resetClock() {
        ClockUtil.reset();
    }

    @Test
    void clockUtilIsOperatonsClock() {
        ClockUtil.setCurrentTime(Date.from(FIXED));

        assertThat(ClockUtil.getCurrentTime()).isEqualTo(Date.from(FIXED));
        assertThat(org.operaton.bpm.engine.impl.util.ClockUtil.getCurrentTime()).isEqualTo(Date.from(FIXED));

        org.operaton.bpm.engine.impl.util.ClockUtil.setCurrentTime(Date.from(FIXED.plusSeconds(60)));
        assertThat(ClockUtil.getCurrentTime()).isEqualTo(Date.from(FIXED.plusSeconds(60)));

        ClockUtil.reset();
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
        assertThat(org.operaton.bpm.engine.impl.util.ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    @Test
    void durationHelperCountsFromOperatonsClock() throws Exception {
        ClockUtil.setCurrentTime(Date.from(FIXED));

        assertThat(new DurationHelper("P2DT12H").getDateAfter()).isEqualTo(Date.from(FIXED.plus(Duration.ofHours(60))));
        assertThat(new DurationHelper("PT90S").getDateAfter()).isEqualTo(Date.from(FIXED.plusSeconds(90)));
    }

    @Test
    void durationHelperFailsLikeTheEngineOnAnInvalidExpression() {
        // the engine's own failure (not an engine exception) is not translated
        assertThatThrownBy(() -> new DurationHelper("not a duration"))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid format: \"not a duration\"");
    }

    @Test
    void timerJobIsATimerEntityWithItsHandlerTypeAndConfiguration() {
        ClockUtil.setCurrentTime(Date.from(FIXED));
        String id = engine.getRuntimeService().startProcessInstanceByKey("jobs").getId();
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getId());

        Job job = foreign.getManagementService()
                .createJobQuery()
                .processInstanceId(id)
                .singleResult();

        assertThat(job).isInstanceOf(TimerEntity.class);
        TimerEntity timer = (TimerEntity) job;
        assertThat(timer.getType()).isEqualTo("timer");
        assertThat(timer.getJobHandlerType()).isEqualTo("timer-intermediate-transition");
        assertThat(timer.getJobHandlerConfigurationRaw()).isEqualTo("wait");
        assertThat(timer.getDuedate()).isEqualTo(Date.from(FIXED.plus(Duration.ofDays(1))));
        assertThat(timer.getProcessInstanceId()).isEqualTo(id);
        // the same engine job object seen twice is the same facade; a second query loads the job again: equal, not same
        org.operaton.bpm.engine.impl.persistence.entity.JobEntity operatonJob =
                Bridge.toOperaton(job, org.operaton.bpm.engine.impl.persistence.entity.JobEntity.class);
        assertThat(operatonJob.getId()).isEqualTo(job.getId());
        assertThat(Bridge.toForeign(operatonJob, Job.class)).isSameAs(job);
        assertThat(foreign.getManagementService()
                        .createJobQuery()
                        .processInstanceId(id)
                        .singleResult())
                .isEqualTo(job);
        assertThatThrownBy(timer::getRepeat)
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the CIB seven bridge: TimerEntity#getRepeat");
    }

    @Test
    void messageJobIsAJobEntityButNotATimer() {
        String id = engine.getRuntimeService().startProcessInstanceByKey("jobs").getId();

        Job job = foreign.getManagementService()
                .createJobQuery()
                .processInstanceId(id)
                .singleResult();

        assertThat(job).isInstanceOf(JobEntity.class).isNotInstanceOf(TimerEntity.class);
        JobEntity entity = (JobEntity) job;
        assertThat(entity.getType()).isEqualTo("message");
        assertThat(entity.getJobHandlerType()).isEqualTo("async-continuation");
        assertThat(entity.getJobHandlerConfigurationRaw()).isEqualTo("transition-create-scope");
        assertThat(entity.getRetries()).isEqualTo(3);
    }

    @Test
    void activityInstanceTreeCrossesAsArrays() {
        String id = engine.getRuntimeService().startProcessInstanceByKey("jobs").getId();
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(id)
                        .singleResult()
                        .getId());
        String timerJobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(id)
                .singleResult()
                .getId();
        engine.getManagementService().executeJob(timerJobId);

        ActivityInstance root = foreign.getRuntimeService().getActivityInstance(id);

        ActivityInstance[] children = root.getChildActivityInstances();
        assertThat(children).hasSize(1);
        assertThat(children[0].getActivityId()).isEqualTo("review");
        assertThat(children[0].getChildActivityInstances()).isEmpty();
        assertThat(root.getChildTransitionInstances()).isEmpty();
        assertThat(root.getActivityInstances("review")).hasSize(1);
        assertThat(root.getActivityInstances("review")[0].getId()).isEqualTo(children[0].getId());
    }

    @Test
    void transitionInstanceOfAnAsyncJobCrossesAsAnArray() {
        String id = engine.getRuntimeService().startProcessInstanceByKey("jobs").getId();

        ActivityInstance root = foreign.getRuntimeService().getActivityInstance(id);

        TransitionInstance[] transitions = root.getChildTransitionInstances();
        assertThat(transitions).hasSize(1);
        assertThat(transitions[0].getActivityId()).isEqualTo("work");
        assertThat(root.getTransitionInstances("work")).hasSize(1);
        assertThat(root.getTransitionInstances("work")[0].getId()).isEqualTo(transitions[0].getId());
    }

    @Test
    void arrayConversionKeepsNullElementsAndCopies() {
        org.operaton.bpm.engine.runtime.ActivityInstance operatonInstance =
                org.mockito.Mockito.mock(org.operaton.bpm.engine.runtime.ActivityInstance.class);
        org.mockito.Mockito.when(operatonInstance.getActivityId()).thenReturn("review");
        org.operaton.bpm.engine.runtime.ActivityInstance[] source = {operatonInstance, null};

        ActivityInstance[] converted = Bridge.toForeign(source, ActivityInstance[].class);

        assertThat(converted).hasSize(2);
        assertThat(converted[0].getActivityId()).isEqualTo("review");
        assertThat(converted[1]).isNull();
        // a copy: writing to it does not reach the source, and the source's own element is what the facade wraps
        converted[0] = null;
        assertThat(source[0]).isSameAs(operatonInstance);
        org.operaton.bpm.engine.runtime.ActivityInstance[] back = Bridge.toOperaton(
                Bridge.toForeign(source, ActivityInstance[].class),
                org.operaton.bpm.engine.runtime.ActivityInstance[].class);
        assertThat(back).containsExactly(operatonInstance, null);
        assertThat(back).isNotSameAs(source);
    }

    @Test
    void arrayConversionAcceptsNullAndAlreadyConvertedArrays() {
        assertThat(Bridge.toForeign(null, ActivityInstance[].class)).isNull();
        ActivityInstance[] empty = new ActivityInstance[0];
        assertThat(Bridge.toForeign(empty, ActivityInstance[].class)).isSameAs(empty);
        assertThat(Bridge.toForeign(new org.operaton.bpm.engine.runtime.ActivityInstance[0], ActivityInstance[].class))
                .isInstanceOf(ActivityInstance[].class)
                .isEmpty();
        assertThatThrownBy(() -> Bridge.toForeign(new Object[] {"x"}, ActivityInstance[].class))
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("java.lang.String is not a org.operaton.bpm.engine.runtime.ActivityInstance, "
                        + "cannot convert it to org.cibseven.bpm.engine.runtime.ActivityInstance");
    }
}
