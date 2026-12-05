/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.history.NativeHistoricProcessInstanceQuery;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Queries on the removal time of finished process instances, which the public
 * {@code HistoricProcessInstanceQuery} cannot filter on. They are native queries
 * ({@code HistoryService.createNativeHistoricProcessInstanceQuery}) on the engine's own table
 * ({@code ManagementService.getTableName(HistoricProcessInstance.class)}, prefix included) and its
 * columns {@code END_TIME_}, {@code REMOVAL_TIME_}, {@code PROC_DEF_KEY_} and {@code TENANT_ID_}, the
 * columns the engine's removal-time based cleanup deletes by ({@code REMOVAL_TIME_ <= now}). Plain
 * comparisons only, and no {@code ORDER BY} (paged native queries wrap the statement in a derived
 * table on SQL Server and DB2): bounding is done with counts, ordering in Java.
 *
 * <p>Every query covers the finished instances of the sweep's scope (its key and tenant filters on the
 * instance row) whose end time lies in {@code [fromEnd, toEnd]} and that have a removal time.
 */
final class RemovalTimeQueries {

    private final CommandContext commandContext;
    private final Settings settings;
    private final String table;

    RemovalTimeQueries(CommandContext commandContext, Settings settings) {
        this.commandContext = commandContext;
        this.settings = settings;
        this.table = commandContext
                .getProcessEngineConfiguration()
                .getManagementService()
                .getTableName(HistoricProcessInstance.class);
    }

    /** An optional exclusion of instances that an earlier sweep took already: removal time above, or end time above. */
    record Exclusion(Instant takenUpTo, Instant previousUpper) {}

    /** The number of instances with a removal time at or before {@code until}. */
    long countDueBy(Instant fromEnd, Instant toEnd, Instant until, Exclusion exclusion) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        String where = scope(fromEnd, toEnd, parameters) + dueBy(until, exclusion, parameters);
        return nativeQuery("SELECT COUNT(*) FROM " + table + " WHERE " + where, parameters)
                .count();
    }

    /** The instances with a removal time at or before {@code until}. */
    List<HistoricProcessInstance> dueBy(Instant fromEnd, Instant toEnd, Instant until, Exclusion exclusion) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        String where = scope(fromEnd, toEnd, parameters) + dueBy(until, exclusion, parameters);
        return nativeQuery("SELECT * FROM " + table + " WHERE " + where, parameters)
                .list();
    }

    /**
     * The instances with the earliest removal time after {@code after} that an earlier sweep did not take
     * (see {@link Exclusion}); empty if there is none.
     */
    List<HistoricProcessInstance> earliestAfter(Instant fromEnd, Instant toEnd, Instant after, Exclusion exclusion) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        String where = scope(fromEnd, toEnd, parameters) + notTaken(exclusion, parameters);
        parameters.put("removedAfter", Date.from(after));
        String sql =
                "SELECT * FROM " + table + " WHERE " + where + " AND REMOVAL_TIME_ = (SELECT MIN(REMOVAL_TIME_) FROM "
                        + table + " WHERE " + where + " AND REMOVAL_TIME_ > #{removedAfter})";
        return nativeQuery(sql, parameters).list();
    }

    private String scope(Instant fromEnd, Instant toEnd, Map<String, Object> parameters) {
        parameters.put("fromEnd", Date.from(fromEnd));
        parameters.put("toEnd", Date.from(toEnd));
        StringBuilder where = new StringBuilder(
                "END_TIME_ IS NOT NULL AND END_TIME_ >= #{fromEnd} AND END_TIME_ <= #{toEnd} AND REMOVAL_TIME_ IS NOT NULL");
        in(where, "PROC_DEF_KEY_", "key", settings.sweepProcessDefinitionKeys(), parameters);
        in(where, "TENANT_ID_", "tenant", settings.sweepTenantIds(), parameters);
        return where.toString();
    }

    private static String dueBy(Instant until, Exclusion exclusion, Map<String, Object> parameters) {
        parameters.put("until", Date.from(until));
        return " AND REMOVAL_TIME_ <= #{until}" + notTaken(exclusion, parameters);
    }

    /** Leaves out what the previous urgent lane took: removal time up to its bound, end time within its window. */
    private static String notTaken(Exclusion exclusion, Map<String, Object> parameters) {
        if (exclusion == null) {
            return "";
        }
        parameters.put("takenUpTo", Date.from(exclusion.takenUpTo()));
        parameters.put("previousUpper", Date.from(exclusion.previousUpper()));
        return " AND (REMOVAL_TIME_ > #{takenUpTo} OR END_TIME_ > #{previousUpper})";
    }

    private static void in(
            StringBuilder where, String column, String name, Set<String> values, Map<String, Object> parameters) {
        if (values.isEmpty()) {
            return;
        }
        where.append(" AND ").append(column).append(" IN (");
        int i = 0;
        for (String value : values) {
            String parameter = name + i;
            parameters.put(parameter, value);
            where.append(i == 0 ? "" : ", ").append("#{").append(parameter).append('}');
            i++;
        }
        where.append(')');
    }

    private NativeHistoricProcessInstanceQuery nativeQuery(String sql, Map<String, Object> parameters) {
        NativeHistoricProcessInstanceQuery query = commandContext
                .getProcessEngineConfiguration()
                .getHistoryService()
                .createNativeHistoricProcessInstanceQuery()
                .sql(sql);
        parameters.forEach(query::parameter);
        return query;
    }
}
