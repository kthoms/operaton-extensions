/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.example;

import com.google.cloud.NoCredentials;
import com.google.cloud.bigquery.BigQuery;
import com.google.cloud.bigquery.BigQueryOptions;
import com.google.cloud.bigquery.DatasetInfo;
import com.google.cloud.bigquery.Field;
import com.google.cloud.bigquery.InsertAllRequest;
import com.google.cloud.bigquery.InsertAllResponse;
import com.google.cloud.bigquery.Schema;
import com.google.cloud.bigquery.StandardSQLTypeName;
import com.google.cloud.bigquery.StandardTableDefinition;
import com.google.cloud.bigquery.TableId;
import com.google.cloud.bigquery.TableInfo;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectionConfig;
import io.github.kthoms.operaton.connector.bigquery.spring.BigqueryProperties;
import java.util.Map;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Creates the dataset {@code sales} with the tables {@code orders} and {@code audit} and a few orders in the BigQuery
 * emulator, so the example runs without a Google Cloud project. Active only with {@code example.demo-data=true}; the
 * connector itself never creates datasets or tables.
 */
@Component
@ConditionalOnProperty(name = "example.demo-data", havingValue = "true")
public class DemoData implements ApplicationRunner {

    private final BigqueryProperties properties;

    public DemoData(BigqueryProperties properties) {
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        BigqueryConnectionConfig config = properties.getConnections().get(properties.getDefaultConnection());
        if (config == null || config.getEndpoint() == null) {
            throw new IllegalStateException(
                    "example.demo-data=true needs the default connection to have an emulator endpoint");
        }
        BigQuery bigquery = BigQueryOptions.newBuilder()
                .setProjectId(config.getProjectId())
                .setHost(config.getEndpoint())
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
        bigquery.create(DatasetInfo.of("sales"));
        create(
                bigquery,
                "orders",
                Schema.of(
                        Field.of("id", StandardSQLTypeName.INT64),
                        Field.of("customer", StandardSQLTypeName.STRING),
                        Field.of("amount", StandardSQLTypeName.NUMERIC),
                        Field.of("created", StandardSQLTypeName.TIMESTAMP)));
        create(
                bigquery,
                "audit",
                Schema.of(
                        Field.of("month", StandardSQLTypeName.STRING),
                        Field.of("total", StandardSQLTypeName.NUMERIC),
                        Field.of("orders", StandardSQLTypeName.INT64)));
        InsertAllResponse response = bigquery.insertAll(InsertAllRequest.newBuilder(TableId.of("sales", "orders"))
                .addRow(Map.of("id", 1, "customer", "acme", "amount", "10.50", "created", "2026-01-05T10:00:00Z"))
                .addRow(Map.of("id", 2, "customer", "acme", "amount", "99.99", "created", "2026-01-20T11:30:00Z"))
                .addRow(Map.of("id", 3, "customer", "globex", "amount", "5.00", "created", "2026-01-31T23:00:00Z"))
                .addRow(Map.of("id", 4, "customer", "globex", "amount", "42.00", "created", "2026-02-02T08:15:00Z"))
                .build());
        if (response.hasErrors()) {
            throw new IllegalStateException("Seeding the demo orders failed: " + response.getInsertErrors());
        }
    }

    private static void create(BigQuery bigquery, String table, Schema schema) {
        bigquery.create(TableInfo.of(TableId.of("sales", table), StandardTableDefinition.of(schema)));
    }
}
