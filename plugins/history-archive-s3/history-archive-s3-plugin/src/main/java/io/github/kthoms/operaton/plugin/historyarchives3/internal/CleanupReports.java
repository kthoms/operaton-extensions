/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.operaton.bpm.engine.impl.incident.DefaultIncidentHandler;
import org.operaton.bpm.engine.impl.incident.IncidentContext;
import org.operaton.bpm.engine.impl.incident.IncidentHandler;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.runtime.Incident;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reports that history cleanup may have removed process instances before the sweep took them, as an
 * engine incident of type {@value #INCIDENT_TYPE} (Cockpit shows it, monitoring can alert on it). A
 * report does not stop the sweep: archiving goes on, so the report never makes the loss bigger.
 *
 * <p>One open incident per {@code configuration}: a condition that persists is reported once, and again
 * only after an operator resolved the incident ({@code HistoryArchive.acceptCleanupGap()}).
 */
public final class CleanupReports {

    /** The incident type of the plugin's cleanup reports. */
    public static final String INCIDENT_TYPE = "history-archive-s3-cleanup";

    /** The configuration of the incident that reports a gap of the sweep. */
    static final String GAP = "sweep-gap";

    /** The configuration prefix of the incident that reports instances due for cleanup when the sweep took them. */
    static final String DUE = "removal-due:";

    /**
     * Default longest incident message: 2000 characters, the width of ACT_RU_INCIDENT.INCIDENT_MSG_ on Oracle
     * (NVARCHAR2(2000)). The engine does not shorten the message of an incident raised through an incident handler,
     * so a longer one fails the command there.
     */
    public static final int DEFAULT_INCIDENT_MESSAGE_LIMIT = 2000;

    /**
     * Largest allowed limit: 4000 characters, the width of the column on PostgreSQL, MySQL, MariaDB, SQL Server, DB2
     * and H2. No supported database stores a longer incident message.
     */
    public static final int MAX_INCIDENT_MESSAGE_LIMIT = 4000;

    private static final Logger LOG = LoggerFactory.getLogger(CleanupReports.class);

    private CleanupReports() {}

    /** The incident handler the plugin registers for {@value #INCIDENT_TYPE}. */
    public static IncidentHandler handler() {
        return new DefaultIncidentHandler(INCIDENT_TYPE);
    }

    /**
     * Raises the incident unless one with the same configuration is open; logs at ERROR either way.
     *
     * <p>The incident references nothing of the engine (no execution, job or process definition): a
     * runtime incident with a process definition id would block deleting that definition or its
     * deployment (foreign key {@code ACT_FK_INC_PROCDEF}), since the engine removes runtime incidents only
     * through their execution or job. The definition, if any, is named in the configuration and message.
     * The configurations ({@code sweep-gap}, {@code removal-due:<definition id>}) cannot collide with the
     * engine's (job and external task ids), which matters because {@code DefaultIncidentHandler} resolves by
     * configuration across incident types.
     *
     * @param incidentMessageLimit the longest stored message, see {@link #DEFAULT_INCIDENT_MESSAGE_LIMIT}; a longer
     *     message is cut and ends in {@code ...} (the log line keeps it whole)
     * @return {@code true} if a new incident was raised
     */
    static boolean report(
            CommandContext commandContext,
            String configuration,
            String tenantId,
            String message,
            int incidentMessageLimit) {
        LOG.error("History Archive S3: {}", message);
        if (!commandContext
                .getIncidentManager()
                .findIncidentByConfigurationAndIncidentType(configuration, INCIDENT_TYPE)
                .isEmpty()) {
            return false;
        }
        IncidentContext context = new IncidentContext();
        context.setConfiguration(configuration);
        context.setTenantId(tenantId);
        handlerOf(commandContext).handleIncident(context, truncate(message, incidentMessageLimit));
        return true;
    }

    /**
     * Resolves every open cleanup report: an operator's acknowledgement.
     *
     * @return the number of resolved incidents
     */
    public static int resolveAll(CommandContext commandContext) {
        List<Incident> open = commandContext
                .getProcessEngineConfiguration()
                .getRuntimeService()
                .createIncidentQuery()
                .incidentType(INCIDENT_TYPE)
                .list();
        Set<String> configurations = new LinkedHashSet<>();
        open.forEach(incident -> configurations.add(incident.getConfiguration()));
        for (String configuration : configurations) {
            IncidentContext context = new IncidentContext();
            context.setConfiguration(configuration);
            handlerOf(commandContext).resolveIncident(context);
        }
        return open.size();
    }

    private static IncidentHandler handlerOf(CommandContext commandContext) {
        IncidentHandler handler = commandContext.getProcessEngineConfiguration().getIncidentHandler(INCIDENT_TYPE);
        if (handler == null) {
            throw new IllegalStateException("The incident handler '" + INCIDENT_TYPE
                    + "' of History Archive S3 is not registered in the engine");
        }
        return handler;
    }

    /**
     * The message cut to at most {@code limit} characters, ending in {@code ...} when cut and the limit leaves room.
     * The cut never splits a surrogate pair: when the last kept character is a high surrogate, it goes too.
     */
    static String truncate(String message, int limit) {
        if (message.length() <= limit) {
            return message;
        }
        String suffix = limit > 3 ? "..." : "";
        int end = limit - suffix.length();
        if (end > 0 && Character.isHighSurrogate(message.charAt(end - 1))) {
            end--;
        }
        return message.substring(0, end) + suffix;
    }
}
