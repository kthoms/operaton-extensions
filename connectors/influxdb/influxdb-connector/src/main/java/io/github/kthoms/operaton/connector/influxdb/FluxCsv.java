/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.influxdb;

import java.math.BigInteger;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the annotated CSV that {@code /api/v2/query} answers (with the {@code datatype}
 * annotation): one or more tables separated by an empty line, each with its annotation row, its
 * header row and its data rows. Cells become typed values by the datatype row; an empty cell is
 * {@code null}. A query error that InfluxDB reports inside the stream fails the call. Not API.
 */
final class FluxCsv {

    /** The rows read, and whether more rows than the limit existed. */
    record Rows(List<Map<String, Object>> rows, boolean truncated) {}

    private final String text;
    private int offset;

    private FluxCsv(String text) {
        this.text = text;
    }

    /**
     * Parses the answer.
     *
     * @param csv the answer body
     * @param maxRows the most rows to return
     * @param truncate {@code true}: more rows than {@code maxRows} return the first ones; {@code false}: they fail
     * @throws InfluxdbException for malformed CSV, a value that does not match its datatype, an error reported in
     *     the stream or too many rows
     */
    static Rows parse(String csv, int maxRows, boolean truncate) {
        FluxCsv reader = new FluxCsv(csv);
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> header = null;
        List<String> types = null;
        List<String> record;
        while ((record = reader.record()) != null) {
            if (record.size() == 1 && record.get(0).isEmpty()) {
                header = null;
                types = null;
                continue;
            }
            String first = record.get(0);
            if (first.startsWith("#")) {
                if (first.equals("#datatype")) {
                    types = record;
                }
                continue;
            }
            if (header == null) {
                header = record;
                if (header.size() == 3
                        && header.get(1).equals("error")
                        && header.get(2).equals("reference")) {
                    throw new InfluxdbException(
                            "the query failed: InfluxDB reported an error inside the result stream (see its log)");
                }
                continue;
            }
            if (record.size() != header.size()) {
                throw new InfluxdbException(
                        "malformed query result: a row has " + record.size() + " cells, the header " + header.size());
            }
            if (rows.size() == maxRows) {
                if (truncate) {
                    return new Rows(rows, true);
                }
                throw new InfluxdbException("the query returned more than " + maxRows
                        + " rows; narrow it with limit() or raise maxRows, or set truncate=true to keep the first "
                        + maxRows);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i < header.size(); i++) {
                String type = types != null && i < types.size() ? types.get(i) : "string";
                row.put(header.get(i), convert(type, record.get(i)));
            }
            rows.add(row);
        }
        return new Rows(rows, false);
    }

    private static Object convert(String type, String cell) {
        if (cell.isEmpty()) {
            return null;
        }
        try {
            return switch (type) {
                case "long" -> Long.parseLong(cell);
                case "unsignedLong" -> {
                    BigInteger value = new BigInteger(cell);
                    yield value.bitLength() < 64 ? (Object) value.longValue() : value;
                }
                case "double" ->
                    switch (cell) {
                        case "+Inf" -> Double.POSITIVE_INFINITY;
                        case "-Inf" -> Double.NEGATIVE_INFINITY;
                        case "NaN" -> Double.NaN;
                        default -> Double.parseDouble(cell);
                    };
                case "boolean" -> {
                    if (!cell.equals("true") && !cell.equals("false")) {
                        throw new NumberFormatException("not a boolean");
                    }
                    yield Boolean.parseBoolean(cell);
                }
                case "dateTime:RFC3339", "dateTime:RFC3339Nano" -> Instant.parse(cell);
                default -> cell;
            };
        } catch (NumberFormatException | DateTimeParseException ignored) {
            // the exception quotes the value: it is not chained
            throw new InfluxdbException("malformed query result: a value does not match its column type " + type);
        }
    }

    /** The next record, an empty single cell for an empty line, or {@code null} at the end. */
    private List<String> record() {
        if (offset >= text.length()) {
            return null;
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        while (true) {
            if (offset >= text.length()) {
                cells.add(cell.toString());
                return cells;
            }
            char c = text.charAt(offset++);
            if (c == '"' && cell.length() == 0) {
                quoted(cell);
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && offset < text.length() && text.charAt(offset) == '\n') {
                    offset++;
                }
                cells.add(cell.toString());
                return cells;
            } else {
                cell.append(c);
            }
        }
    }

    private void quoted(StringBuilder cell) {
        while (offset < text.length()) {
            char c = text.charAt(offset++);
            if (c == '"') {
                if (offset < text.length() && text.charAt(offset) == '"') {
                    cell.append('"');
                    offset++;
                } else {
                    return;
                }
            } else if (c == '\r' && offset < text.length() && text.charAt(offset) == '\n') {
                // InfluxDB writes a line feed inside a cell as CRLF (and drops a lone CR)
                continue;
            } else {
                cell.append(c);
            }
        }
        throw new InfluxdbException("malformed query result: a quoted cell is not closed");
    }
}
