/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import java.util.List;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.history.event.HistoryEventTypes;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.CommandContextListener;
import org.operaton.bpm.engine.impl.persistence.entity.HistoricIncidentEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.runtime.Incident;

/**
 * Removes the history of a process SLA job: its historic job log rows and the historic incidents of its failures. The
 * job carries no process instance id and no execution, so the engine gives those rows no process instance id, no root
 * process instance id and no removal time, and history cleanup never reaches them: without this class every process SLA
 * would leave rows in {@code ACT_HI_JOB_LOG} (and, after failed retries, in {@code ACT_HI_INCIDENT}) for ever.
 *
 * <p>This is the only place that uses these engine internals, which are not public API and identical in Operaton
 * 2.0.0, 2.1.6 and 2.2.2: {@code HistoricJobLogManager#deleteHistoricJobLogByJobId}, {@code IncidentManager} and
 * {@code HistoricIncidentManager}. The risk: a minor that renames or removes one breaks the build of that minor, which
 * is the signal to fix it here.
 *
 * <ul>
 *   <li>Job log: a bulk delete by job id. The engine runs bulk deletes after the inserts of the same command, so the
 *       row that the success or delete event of this command writes is removed too. {@code ACT_HI_JOB_LOG} has no index
 *       on {@code JOB_ID_}, so without the index of the README the statement scans the table; the plugin warns at
 *       startup when the index is missing ({@link SlaJobLogIndexCheck}). Nothing is queued when the history level
 *       writes no job log (below {@code full}), so only history level full pays.
 *   <li>Incidents: the historic incident has the id of the runtime incident, which is found by the indexed
 *       configuration column ({@code CONFIGURATION_}, the job id); the historic row is deleted by primary key when the
 *       command closes, after the engine wrote its end event for the incident.
 * </ul>
 */
final class SlaJobLog {

    private static final String FAILED_JOB_INCIDENT = "failedJob";

    private SlaJobLog() {}

    /** Queues the removal of the history of the job; call from the job handler's {@code onDelete}. */
    static void purge(JobEntity job) {
        CommandContext commandContext = Context.getCommandContext();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (configuration.getHistoryLevel().isHistoryEventProduced(HistoryEventTypes.JOB_CREATE, job)) {
            commandContext.getHistoricJobLogManager().deleteHistoricJobLogByJobId(job.getId());
        }
        List<Incident> incidents = commandContext
                .getIncidentManager()
                .findIncidentByConfigurationAndIncidentType(job.getId(), FAILED_JOB_INCIDENT);
        if (!incidents.isEmpty()) {
            commandContext.registerCommandContextListener(new DeleteHistoricIncidents(
                    incidents.stream().map(Incident::getId).toList()));
        }
    }

    /** Runs when the command closes, before the engine writes to the database: the incident's end event is in by then. */
    private static final class DeleteHistoricIncidents implements CommandContextListener {

        private final List<String> incidentIds;

        DeleteHistoricIncidents(List<String> incidentIds) {
            this.incidentIds = incidentIds;
        }

        @Override
        public void onCommandContextClose(CommandContext commandContext) {
            for (String id : incidentIds) {
                // no row below the history level that records incidents: nothing to delete then
                HistoricIncidentEntity historic =
                        commandContext.getHistoricIncidentManager().findHistoricIncidentById(id);
                if (historic != null) {
                    commandContext.getDbEntityManager().delete(historic);
                }
            }
        }

        @Override
        public void onCommandFailed(CommandContext commandContext, Throwable t) {
            // the command failed: nothing was written, nothing to delete (the engine reports the failure)
        }
    }
}
