/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.example;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The process's glue between the query result and the audit row; used in expressions as {@code reportData}. */
@Component("reportData")
public class ReportData {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The query parameters of {@code monthly-totals}: the month as {@code yyyy-MM}, bound as a parameter. */
    public Map<String, Object> parameters(String month) {
        if (month == null || !month.matches("\\d{4}-\\d{2}")) {
            throw new IllegalArgumentException("The process variable 'month' must look like 2026-01, was: " + month);
        }
        return Map.of("month", month);
    }

    /** The audit row for {@code month} from the one row of {@code monthly-totals}. */
    public List<Map<String, Object>> auditRows(String month, String totalsJson) {
        try {
            List<Map<String, Object>> rows = MAPPER.readValue(totalsJson, new TypeReference<>() {});
            if (rows.size() != 1) {
                throw new IllegalStateException(
                        "monthly-totals must return exactly one row, returned " + rows.size() + ": " + totalsJson);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("month", month);
            row.put("total", rows.get(0).get("total"));
            row.put("orders", rows.get(0).get("orders"));
            return List.of(row);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The result of monthly-totals is not JSON: " + e.getOriginalMessage(), e);
        }
    }
}
