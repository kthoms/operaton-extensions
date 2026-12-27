/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import com.google.cloud.NoCredentials;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryOptions;
import com.google.cloud.bigquery.DatasetInfo;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.FieldValueList;
import com.google.cloud.bigquery.InsertAllRequest;
import com.google.cloud.bigquery.InsertAllResponse;
import com.google.cloud.bigquery.QueryJobConfiguration;
import com.google.cloud.bigquery.Schema;
import com.google.cloud.bigquery.StandardSQLTypeName;
import com.google.cloud.bigquery.StandardTableDefinition;
import com.google.cloud.bigquery.TableId;
import com.google.cloud.bigquery.TableInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * One BigQuery emulator ({@code ghcr.io/goccy/bigquery-emulator}) shared by all tests of the JVM, on a random host
 * port, with helpers that create datasets and tables and read data back through an independent client, bypassing the
 * code under test. The endpoint is also published as the system property {@code bigquery.test.endpoint}.
 */
final class EmulatorSupport {

    static final String IMAGE = "ghcr.io/goccy/bigquery-emulator:0.6.6";
    static final String PROJECT = "test-project";

    static final GenericContainer<?> CONTAINER = new GenericContainer<>(IMAGE)
            .withCommand("--project=" + PROJECT)
            .withExposedPorts(9050)
            .waitingFor(Wait.forLogMessage(".*REST server listening.*", 1));

    static {
        CONTAINER.start();
        System.setProperty("bigquery.test.endpoint", endpoint());
    }

    private static final BigQuery CLIENT = BigQueryOptions.newBuilder()
            .setProjectId(PROJECT)
            .setHost(endpoint())
            .setCredentials(NoCredentials.getInstance())
            .build()
            .getService();

    private EmulatorSupport() {}

    static String endpoint() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(9050);
    }

    /** A connection configuration for the emulator; the emulator speaks plain http on whatever host Docker reports. */
    static BigqueryConnectionConfig config() {
        BigqueryConnectionConfig config = new BigqueryConnectionConfig();
        config.setProjectId(PROJECT);
        config.setEndpoint(endpoint());
        config.setAnonymous(true);
        config.setAllowInsecureHttp(true);
        config.setMaxRetries(1);
        return config;
    }

    /** Creates a dataset with a unique name. */
    static String newDataset() {
        String name = "ds_" + UUID.randomUUID().toString().replace('-', '_').substring(0, 12);
        CLIENT.create(DatasetInfo.of(name));
        return name;
    }

    /** Creates a table with columns of the given names and types. */
    static TableId newTable(String dataset, String table, Object... namesAndTypes) {
        List<Field> fields = new ArrayList<>();
        for (int i = 0; i < namesAndTypes.length; i += 2) {
            fields.add(Field.of((String) namesAndTypes[i], (StandardSQLTypeName) namesAndTypes[i + 1]));
        }
        TableId id = TableId.of(PROJECT, dataset, table);
        CLIENT.create(TableInfo.of(id, StandardTableDefinition.of(Schema.of(fields))));
        return id;
    }

    static void seed(String dataset, String table, List<Map<String, Object>> rows) {
        InsertAllRequest.Builder request = InsertAllRequest.newBuilder(TableId.of(PROJECT, dataset, table));
        rows.forEach(request::addRow);
        InsertAllResponse response = CLIENT.insertAll(request.build());
        if (response.hasErrors()) {
            throw new IllegalStateException("cannot seed " + dataset + "." + table + ": " + response.getInsertErrors());
        }
    }

    /** All rows of a query as text values, read by the independent client. */
    static List<List<String>> select(String sql) {
        try {
            List<List<String>> rows = new ArrayList<>();
            for (FieldValueList row :
                    CLIENT.query(QueryJobConfiguration.of(sql)).iterateAll()) {
                List<String> values = new ArrayList<>();
                row.forEach(v -> values.add(v.isNull() ? null : v.getStringValue()));
                rows.add(values);
            }
            return rows;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while running " + sql, e);
        }
    }
}
