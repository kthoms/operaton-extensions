/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;

/** Helpers shared by the engine tests. */
public final class EngineFixtures {

    /** The fixed "now" of the engine tests. */
    public static final Instant T0 = Instant.parse("2026-03-06T10:00:00Z");

    private EngineFixtures() {}

    public static void clockAt(Instant instant) {
        ClockUtil.setCurrentTime(Date.from(instant));
    }

    public static void deploy(ProcessEngine engine, String... resources) {
        var deployment = engine.getRepositoryService().createDeployment();
        for (String resource : resources) {
            deployment.addClasspathResource("processes/" + resource + ".bpmn20.xml");
        }
        deployment.deploy();
    }

    public static void cleanUp(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeploymentQuery()
                .list()
                .forEach(d -> engine.getRepositoryService().deleteDeployment(d.getId(), true, true, true));
    }

    public static String start(ProcessEngine engine, String key, String businessKey) {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(key, businessKey)
                .getId();
    }

    /**
     * The breach jobs of a process instance, by due date: the timer jobs of its user task SLAs (engine timeout
     * listeners, they carry the instance id) and the job of its process SLA (it carries no instance id, only its
     * configuration does).
     */
    public static List<Job> jobs(ProcessEngine engine, String processInstanceId) {
        return engine.getManagementService().createJobQuery().orderByJobDuedate().asc().list().stream()
                .filter(job ->
                        processInstanceId.equals(job.getProcessInstanceId()) || isProcessJobOf(job, processInstanceId))
                .toList();
    }

    private static boolean isProcessJobOf(Job job, String processInstanceId) {
        return job instanceof JobEntity entity
                && "sla-breach".equals(entity.getJobHandlerType())
                && entity.getJobHandlerConfigurationRaw().contains("|" + processInstanceId + "|");
    }

    public static long executableJobs(ProcessEngine engine, String processInstanceId) {
        return jobs(engine, processInstanceId).stream()
                .filter(job -> !job.isSuspended()
                        && job.getRetries() > 0
                        && !job.getDuedate()
                                .toInstant()
                                .isAfter(ClockUtil.getCurrentTime().toInstant()))
                .count();
    }

    public static Task task(ProcessEngine engine, String processInstanceId, String definitionKey) {
        return engine.getTaskService()
                .createTaskQuery()
                .processInstanceId(processInstanceId)
                .taskDefinitionKey(definitionKey)
                .singleResult();
    }

    public static Instant due(Job job) {
        return job.getDuedate().toInstant();
    }
}
