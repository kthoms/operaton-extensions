/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The connection the engine tests run against, built from the system properties {@code bigquery.test.endpoint} and
 * {@code bigquery.test.dataset} that {@link AbstractEngineTest} publishes. Called from {@code operaton.cfg.xml}.
 */
public final class TestConnections {

    private TestConnections() {}

    public static BigqueryConnectionConfig reporting() {
        BigqueryConnectionConfig config = EmulatorSupport.config();
        config.setEndpoint(System.getProperty("bigquery.test.endpoint"));
        Map<String, String> queries = new LinkedHashMap<>();
        // the emulator does not apply a default dataset, so the tables are qualified
        String orders = System.getProperty("bigquery.test.dataset") + ".orders";
        queries.put(
                "orders-by-customer",
                "SELECT id, customer, amount, created FROM " + orders + " WHERE customer = @customer ORDER BY id");
        queries.put("order-count", "SELECT COUNT(*) AS n FROM " + orders);
        queries.put("orders-over", "SELECT id FROM " + orders + " WHERE amount > @minimum ORDER BY id");
        config.setQueries(queries);
        config.setMaxRowLimit(50);
        config.setDefaultRowLimit(10);
        return config;
    }

    public static BigqueryConnectionConfig inline() {
        BigqueryConnectionConfig config = reporting();
        config.setAllowInlineQueries(true);
        return config;
    }
}
