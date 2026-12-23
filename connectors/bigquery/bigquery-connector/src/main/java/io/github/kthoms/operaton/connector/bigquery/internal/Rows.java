/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Converts the rows of a {@code jobs.getQueryResults} answer (the documented REST shape: a {@code schema} of fields
 * and {@code rows} of {@code f} cells with {@code v} values) into maps and lists of plain Java values: whole numbers as
 * {@code Long}, floating-point numbers as {@code Double}, booleans as {@code Boolean}, exact decimals ({@code
 * NUMERIC}, {@code BIGNUMERIC}) as text, timestamps as ISO-8601 text in UTC, bytes as Base64 text, dates and times as
 * the text BigQuery returns, records as maps and repeated fields as lists. Not API.
 */
public final class Rows {

    /** The deepest nesting of records and arrays that is converted (BigQuery itself allows 15). */
    private static final int MAX_DEPTH = 64;

    private Rows() {}

    /** The columns of a schema: {@code schema.fields} of the answer. */
    public static List<Column> columns(JsonObject schema) {
        List<Column> columns = new ArrayList<>();
        if (schema == null || !schema.has("fields") || !schema.get("fields").isJsonArray()) {
            return columns;
        }
        for (JsonElement field : schema.getAsJsonArray("fields")) {
            JsonObject object = field.getAsJsonObject();
            String name = string(object, "name");
            String type = string(object, "type");
            if (name == null || type == null) {
                throw new BigqueryConnectorException("The BigQuery schema has a field without a name or a type (name: "
                        + (name == null ? "missing" : "'" + name + "'") + ", type: "
                        + (type == null ? "missing" : "'" + type + "'") + ")");
            }
            JsonObject sub = object.has("fields") ? new JsonObject() : null;
            if (sub != null) {
                sub.add("fields", object.get("fields"));
            }
            columns.add(new Column(
                    name, type.toUpperCase(Locale.ROOT), "REPEATED".equals(string(object, "mode")), columns(sub)));
        }
        return columns;
    }

    /** One column of the schema. */
    public record Column(String name, String type, boolean repeated, List<Column> fields) {}

    /**
     * One row of {@code rows[]} as a map in column order; a failure names the row index and the column, never the
     * value (a result can be personal data, and the message lands in logs and incidents).
     */
    public static Map<String, Object> row(List<Column> columns, JsonObject row, long rowIndex) {
        try {
            return row(columns, row);
        } catch (BigqueryConnectorException e) {
            // the cause of a value failure quotes the value, so it is not carried along
            throw new BigqueryConnectorException("row " + rowIndex + ": " + e.getMessage());
        }
    }

    /** One row of {@code rows[]} as a map in column order. */
    public static Map<String, Object> row(List<Column> columns, JsonObject row) {
        JsonArray cells = row.getAsJsonArray("f");
        if (cells == null || cells.size() != columns.size()) {
            throw new BigqueryConnectorException("A BigQuery row has " + (cells == null ? 0 : cells.size())
                    + " cells for " + columns.size() + " columns of the schema");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            result.put(
                    columns.get(i).name(),
                    value(columns.get(i), cells.get(i).getAsJsonObject().get("v"), 0));
        }
        return result;
    }

    private static Object value(Column column, JsonElement v, int depth) {
        if (depth > MAX_DEPTH) {
            throw new BigqueryConnectorException("A BigQuery value nests deeper than " + MAX_DEPTH + " levels");
        }
        if (v == null || v.isJsonNull()) {
            return null;
        }
        if (column.repeated()) {
            List<Object> list = new ArrayList<>();
            for (JsonElement element : v.getAsJsonArray()) {
                JsonElement inner = element.getAsJsonObject().get("v");
                list.add(inner == null || inner.isJsonNull() ? null : single(column, inner, depth + 1));
            }
            return list;
        }
        return single(column, v, depth);
    }

    private static Object single(Column column, JsonElement v, int depth) {
        try {
            switch (column.type()) {
                case "RECORD", "STRUCT" -> {
                    JsonArray cells = v.getAsJsonObject().getAsJsonArray("f");
                    Map<String, Object> result = new LinkedHashMap<>();
                    for (int i = 0; i < column.fields().size(); i++) {
                        result.put(
                                column.fields().get(i).name(),
                                value(
                                        column.fields().get(i),
                                        cells.get(i).getAsJsonObject().get("v"),
                                        depth + 1));
                    }
                    return result;
                }
                case "INTEGER", "INT64" -> {
                    return Long.parseLong(v.getAsString());
                }
                case "FLOAT", "FLOAT64" -> {
                    return Double.parseDouble(v.getAsString());
                }
                case "BOOLEAN", "BOOL" -> {
                    String text = v.getAsString();
                    if (text.equals("true") || text.equals("false")) {
                        return text.equals("true");
                    }
                    throw new IllegalStateException("not true or false");
                }
                case "TIMESTAMP" -> {
                    return timestamp(v.getAsString());
                }
                default -> {
                    // STRING, BYTES (Base64), NUMERIC, BIGNUMERIC, DATE, DATETIME, TIME, GEOGRAPHY, JSON, INTERVAL:
                    // BigQuery's own text
                    return v.isJsonPrimitive() ? v.getAsString() : v.toString();
                }
            }
        } catch (NumberFormatException | IllegalStateException | ClassCastException | ArithmeticException e) {
            throw new BigqueryConnectorException(
                    "Column '" + column.name() + "' (" + column.type() + ") has a value in an unexpected form ("
                            + e.getClass().getSimpleName() + "; the value is left out of the message)");
        }
    }

    /**
     * A timestamp as BigQuery sends it: whole microseconds since the epoch ({@code useInt64Timestamp}), or seconds
     * as a decimal ({@code 1.7701920123E9}).
     */
    public static String timestamp(String text) {
        BigDecimal number = Decimals.parse(text);
        BigDecimal micros = text.contains(".") || text.contains("E") || text.contains("e")
                ? number.movePointRight(6).setScale(0, RoundingMode.HALF_EVEN)
                : number;
        long total = micros.longValueExact();
        return Instant.ofEpochSecond(Math.floorDiv(total, 1_000_000L), Math.floorMod(total, 1_000_000L) * 1000L)
                .toString();
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull()
                ? object.get(key).getAsString()
                : null;
    }
}
