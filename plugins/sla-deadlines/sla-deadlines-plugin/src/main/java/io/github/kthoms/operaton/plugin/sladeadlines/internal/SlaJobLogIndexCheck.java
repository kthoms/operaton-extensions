/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.event.HistoryEventTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Warns at startup when {@code ACT_HI_JOB_LOG} has no index on {@code JOB_ID_} and the history level writes job logs.
 * The plugin deletes the job log rows of its process SLA jobs by job id ({@link SlaJobLog}); the engine ships no index
 * for that column, so each delete scans the table, which at history level full holds a row per job event of the whole
 * engine. On MySQL and MariaDB such a delete also locks the rows it scans and can deadlock with the job executor's
 * inserts. The warning carries the statement that creates the index. Stateless.
 */
public final class SlaJobLogIndexCheck {

    /** Name of the recommended index. */
    public static final String INDEX_NAME = "SLA_IDX_HI_JOB_LOG_JOB_ID";

    private static final Logger LOG = LoggerFactory.getLogger(SlaJobLogIndexCheck.class);
    private static final String TABLE = "ACT_HI_JOB_LOG";
    private static final String COLUMN = "JOB_ID_";

    private SlaJobLogIndexCheck() {}

    /** Checks the database of an engine that was built; logs at {@code WARN} when the index is missing or cannot be checked. */
    public static void check(ProcessEngineConfigurationImpl configuration) {
        if (!configuration.getHistoryLevel().isHistoryEventProduced(HistoryEventTypes.JOB_CREATE, null)) {
            return;
        }
        String prefix = configuration.getDatabaseTablePrefix() == null ? "" : configuration.getDatabaseTablePrefix();
        String statement = "create index " + INDEX_NAME + " on " + prefix + TABLE + "(" + COLUMN + ")";
        DataSource dataSource = configuration.getDataSource();
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            String schema = prefix.contains(".") ? prefix.substring(0, prefix.indexOf('.')) : connection.getSchema();
            String table = prefix.contains(".") ? prefix.substring(prefix.indexOf('.') + 1) + TABLE : prefix + TABLE;
            boolean anyIndex = false;
            for (String name : new String[] {table, table.toLowerCase(), table.toUpperCase()}) {
                try (ResultSet indexes = metaData.getIndexInfo(connection.getCatalog(), schema, name, false, true)) {
                    while (indexes.next()) {
                        anyIndex = true;
                        if (COLUMN.equalsIgnoreCase(indexes.getString("COLUMN_NAME"))
                                && indexes.getShort("ORDINAL_POSITION") == 1) {
                            return;
                        }
                    }
                }
                if (anyIndex) {
                    break;
                }
            }
            if (anyIndex) {
                LOG.warn(
                        "ACT_HI_JOB_LOG has no index on JOB_ID_: deleting the job log rows of a process SLA job scans the"
                                + " table. Create it with: {}",
                        statement);
            } else {
                LOG.warn(
                        "Could not find the indexes of {}{} to check for one on JOB_ID_; if there is none, create it with: {}",
                        prefix,
                        TABLE,
                        statement);
            }
        } catch (SQLException e) {
            LOG.warn(
                    "Could not check ACT_HI_JOB_LOG for an index on JOB_ID_ ({}); if there is none, create it with: {}",
                    e.getMessage(),
                    statement,
                    e);
        }
    }
}
