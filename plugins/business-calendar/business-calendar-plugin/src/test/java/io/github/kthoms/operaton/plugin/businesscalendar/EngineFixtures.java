/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.businesscalendar;

import java.util.Date;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.JobQuery;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;

/** Processes and helpers shared by the engine tests. */
final class EngineFixtures {

    private EngineFixtures() {}

    static void deploy(ProcessEngine engine, String key, BpmnModelInstance model) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(key + ".bpmn", model)
                .deploy();
    }

    static void cleanUp(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeploymentQuery()
                .list()
                .forEach(d -> engine.getRepositoryService().deleteDeployment(d.getId(), true, true, true));
    }

    static void clockAt(String berlinLocalDateTime) {
        ClockUtil.setCurrentTime(Date.from(Calendars.at(berlinLocalDateTime)));
    }

    /** A user task with working-time due and follow-up dates. */
    static BpmnModelInstance userTask(String key, String dueDate, String followUpDate) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .userTask("work")
                .name("Handle ticket")
                .operatonDueDate(dueDate)
                .operatonFollowUpDate(followUpDate)
                .endEvent()
                .done();
    }

    /** A process that waits on an intermediate timer, then on a user task. */
    static BpmnModelInstance intermediateTimer(String key, String duration) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .intermediateCatchEvent("wait")
                .timerWithDuration(duration)
                .userTask("afterTimer")
                .endEvent()
                .done();
    }

    /** A user task with an interrupting boundary timer that leads to a second user task. */
    static BpmnModelInstance boundaryTimer(String key, String duration) {
        return Bpmn.createExecutableProcess(key)
                .operatonHistoryTimeToLive(1)
                .startEvent()
                .userTask("work")
                .boundaryEvent("escalate")
                .timerWithDuration(duration)
                .userTask("escalated")
                .endEvent()
                .done();
    }

    static Job job(ProcessEngine engine, String processInstanceId) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(processInstanceId)
                .singleResult();
    }

    static JobQuery executableJobs(ProcessEngine engine, String processInstanceId) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(processInstanceId)
                .executable();
    }
}
