/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/** Searches every text and binary column of every engine table (H2) for a value. */
final class Database {

    private final DataSource dataSource;

    Database(ProcessEngine engine) {
        this.dataSource = ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration()).getDataSource();
    }

    /**
     * Finds the columns that hold {@code value} (as text, or as UTF-8 bytes) in any row.
     *
     * @param value the value
     * @return {@code TABLE.COLUMN} of every hit
     */
    List<String> columnsContaining(String value) {
        byte[] needle = value.getBytes(StandardCharsets.UTF_8);
        List<String> hits = new ArrayList<>();
        try (Connection connection = dataSource.getConnection()) {
            List<String[]> columns = new ArrayList<>();
            try (PreparedStatement columnQuery = connection.prepareStatement(
                            "select TABLE_NAME, COLUMN_NAME, DATA_TYPE from INFORMATION_SCHEMA.COLUMNS"
                                    + " where TABLE_SCHEMA = 'PUBLIC'");
                    ResultSet rows = columnQuery.executeQuery()) {
                while (rows.next()) {
                    columns.add(new String[] {rows.getString(1), rows.getString(2), rows.getString(3)});
                }
            }
            for (String[] column : columns) {
                String type = column[2].toUpperCase();
                boolean text = type.contains("CHAR") || type.contains("CLOB");
                boolean binary = type.contains("BINARY") || type.contains("BLOB");
                if (!text && !binary) {
                    continue;
                }
                try (PreparedStatement select =
                                connection.prepareStatement("select \"" + column[1] + "\" from \"" + column[0] + "\"");
                        ResultSet rows = select.executeQuery()) {
                    while (rows.next()) {
                        byte[] stored = binary
                                ? rows.getBytes(1)
                                : rows.getString(1) == null
                                        ? null
                                        : rows.getString(1).getBytes(StandardCharsets.UTF_8);
                        if (stored != null && contains(stored, needle)) {
                            hits.add(column[0] + "." + column[1]);
                            break;
                        }
                    }
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("cannot search the database", e);
        }
        return hits;
    }

    /** Whether some engine table holds any row at all (sanity check of the search). */
    int tableCount() {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement query = connection.prepareStatement(
                        "select count(*) from INFORMATION_SCHEMA.TABLES where TABLE_SCHEMA = 'PUBLIC'");
                ResultSet rows = query.executeQuery()) {
            rows.next();
            return rows.getInt(1);
        } catch (SQLException e) {
            throw new IllegalStateException("cannot count the tables", e);
        }
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int start = 0; start <= haystack.length - needle.length; start++) {
            for (int offset = 0; offset < needle.length; offset++) {
                if (haystack[start + offset] != needle[offset]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
