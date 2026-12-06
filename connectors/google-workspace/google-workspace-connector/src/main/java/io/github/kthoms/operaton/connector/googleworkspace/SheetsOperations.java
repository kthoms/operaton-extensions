/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.net.URI;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The Google Sheets operations over the Sheets API v4 values endpoints, see
 * <a href="https://developers.google.com/sheets/api/reference/rest/v4/spreadsheets.values">
 * spreadsheets.values</a>. Stateless apart from its collaborators; thread-safe.
 */
final class SheetsOperations {

    private static final Set<String> VALUE_INPUT = Set.of("RAW", "USER_ENTERED");
    private static final Set<String> INSERT_DATA = Set.of("OVERWRITE", "INSERT_ROWS");
    private static final Set<String> VALUE_RENDER = Set.of("FORMATTED_VALUE", "UNFORMATTED_VALUE", "FORMULA");

    /** The most cells one call writes; larger input fails the call instead of being cut. */
    static final int MAX_CELLS = 500_000;

    private final GoogleHttp http;
    private final String baseUrl;

    SheetsOperations(GoogleHttp http, GoogleAccountConfig config) {
        this.http = http;
        this.baseUrl = config.getSheetsBaseUrl();
    }

    /** {@code sheets.read}: GET {@code values/{range}}; idempotent. */
    Map<String, Object> read(Params p) {
        String spreadsheetId = Urls.id(p.operation(), "spreadsheetId", p.required("spreadsheetId"));
        String range = p.required("range");
        boolean header = p.bool("header", false);
        String render = choice(p, "valueRenderOption", VALUE_RENDER, null);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("majorDimension", "ROWS");
        query.put("valueRenderOption", render);
        GoogleHttp.Response response =
                http.json("GET", valuesUri(p.operation(), spreadsheetId, range, "", query), null, true);
        Map<String, Object> body = response.json();
        List<List<Object>> values = new ArrayList<>();
        if (body.get("values") instanceof List<?> rows) {
            for (Object row : rows) {
                if (!(row instanceof List<?> cells)) {
                    throw new GoogleWorkspaceException(
                            p.operation() + ": Google answered a row that is not a list: " + Params.typeName(row));
                }
                values.add(new ArrayList<>(cells));
            }
        }
        List<Map<String, Object>> records = null;
        if (header) {
            records = records(p.operation(), values);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("range", body.get("range"));
        result.put("rowCount", header ? records.size() : values.size());
        result.put("values", values);
        result.put("valuesJson", Json.write(values));
        result.put("rows", records);
        result.put("rowsJson", records == null ? null : Json.write(records));
        return result;
    }

    /** {@code sheets.append}: POST {@code values/{range}:append}; not idempotent. */
    Map<String, Object> append(Params p) {
        String spreadsheetId = Urls.id(p.operation(), "spreadsheetId", p.required("spreadsheetId"));
        String range = p.required("range");
        List<List<Object>> rows = rows(p, range, spreadsheetId);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("valueInputOption", choice(p, "valueInputOption", VALUE_INPUT, "RAW"));
        query.put("insertDataOption", choice(p, "insertDataOption", INSERT_DATA, "INSERT_ROWS"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("majorDimension", "ROWS");
        payload.put("values", rows);
        GoogleHttp.Response response = http.json(
                "POST", valuesUri(p.operation(), spreadsheetId, range, ":append", query), Json.write(payload), false);
        Map<String, Object> body = response.json();
        Map<String, Object> updates = body.get("updates") instanceof Map<?, ?> map ? cast(map) : Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("updatedRange", updates.get("updatedRange"));
        result.put("updatedRows", updates.get("updatedRows"));
        result.put("updatedColumns", updates.get("updatedColumns"));
        result.put("updatedCells", updates.get("updatedCells"));
        result.put("tableRange", body.get("tableRange"));
        return result;
    }

    /** {@code sheets.update}: PUT {@code values/{range}}; idempotent. */
    Map<String, Object> update(Params p) {
        String spreadsheetId = Urls.id(p.operation(), "spreadsheetId", p.required("spreadsheetId"));
        String range = p.required("range");
        List<List<Object>> rows = rows(p, range, spreadsheetId);
        Map<String, String> query = new LinkedHashMap<>();
        query.put("valueInputOption", choice(p, "valueInputOption", VALUE_INPUT, "RAW"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("range", range);
        payload.put("majorDimension", "ROWS");
        payload.put("values", rows);
        GoogleHttp.Response response =
                http.json("PUT", valuesUri(p.operation(), spreadsheetId, range, "", query), Json.write(payload), true);
        Map<String, Object> body = response.json();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("updatedRange", body.get("updatedRange"));
        result.put("updatedRows", body.get("updatedRows"));
        result.put("updatedColumns", body.get("updatedColumns"));
        result.put("updatedCells", body.get("updatedCells"));
        return result;
    }

    private URI valuesUri(
            String operation, String spreadsheetId, String range, String suffix, Map<String, String> query) {
        return Urls.build(
                baseUrl,
                "/v4/spreadsheets/" + spreadsheetId + "/values/" + Urls.segment(operation, "range", range) + suffix,
                query);
    }

    /** The first row is the header: every other row becomes a map from header name to cell. */
    static List<Map<String, Object>> records(String operation, List<List<Object>> values) {
        List<Map<String, Object>> records = new ArrayList<>();
        if (values.isEmpty()) {
            return records;
        }
        List<Object> header = values.get(0);
        List<String> names = new ArrayList<>();
        for (int i = 0; i < header.size(); i++) {
            Object cell = header.get(i);
            String name = cell == null ? "" : cell.toString().trim();
            if (name.isEmpty()) {
                throw new GoogleWorkspaceException(
                        operation + ": header cell " + (i + 1) + " is blank; every header cell needs a name");
            }
            if (names.contains(name)) {
                throw new GoogleWorkspaceException(operation + ": header cell " + (i + 1)
                        + " repeats an earlier header name; header names must be unique");
            }
            names.add(name);
        }
        for (int r = 1; r < values.size(); r++) {
            List<Object> row = values.get(r);
            if (row.size() > names.size()) {
                throw new GoogleWorkspaceException(operation + ": row " + (r + 1) + " has " + row.size()
                        + " cells but the header names only " + names.size() + " columns");
            }
            Map<String, Object> record = new LinkedHashMap<>();
            for (int c = 0; c < names.size(); c++) {
                // Sheets omits trailing empty cells: a missing cell is an empty cell, so null
                record.put(names.get(c), c < row.size() ? row.get(c) : null);
            }
            records.add(record);
        }
        return records;
    }

    /** The rows to write: list-of-lists as given, list-of-maps arranged by the columns. */
    private List<List<Object>> rows(Params p, String range, String spreadsheetId) {
        Object structured = p.structured("values");
        if (structured == null) {
            throw new GoogleWorkspaceException(p.operation() + ": parameter 'values' is required");
        }
        List<Object> entries = new ArrayList<>();
        if (structured instanceof Map) {
            entries.add(structured);
        } else if (structured instanceof Iterable<?> iterable) {
            iterable.forEach(entries::add);
        } else {
            throw new GoogleWorkspaceException(p.operation() + ": parameter 'values' must be a list of rows");
        }
        if (entries.isEmpty()) {
            throw new GoogleWorkspaceException(p.operation() + ": parameter 'values' must contain at least one row");
        }
        boolean records = entries.get(0) instanceof Map;
        List<String> columns = records ? columns(p, range, spreadsheetId) : null;
        List<List<Object>> rows = new ArrayList<>();
        long cellCount = 0;
        for (int i = 0; i < entries.size(); i++) {
            Object entry = entries.get(i);
            List<Object> row = new ArrayList<>();
            if (records) {
                if (!(entry instanceof Map<?, ?> map)) {
                    throw new GoogleWorkspaceException(p.operation() + ": 'values' mixes maps and other entries; entry "
                            + (i + 1) + " is " + Params.typeName(entry));
                }
                Set<String> unknown = new TreeSet<>();
                map.keySet().forEach(k -> {
                    if (!columns.contains(String.valueOf(k))) {
                        unknown.add(String.valueOf(k));
                    }
                });
                if (!unknown.isEmpty()) {
                    throw new GoogleWorkspaceException(p.operation() + ": entry " + (i + 1) + " has " + unknown.size()
                            + " key(s) that are not among the " + columns.size() + " columns");
                }
                for (String column : columns) {
                    row.add(cell(p.operation(), i, map.get(column)));
                }
            } else {
                if (!(entry instanceof Iterable<?> cells)) {
                    throw new GoogleWorkspaceException(
                            p.operation() + ": 'values' mixes lists and other entries; entry " + (i + 1) + " is "
                                    + Params.typeName(entry));
                }
                for (Object cell : cells) {
                    row.add(cell(p.operation(), i, cell));
                }
            }
            cellCount += row.size();
            if (cellCount > MAX_CELLS) {
                throw new GoogleWorkspaceException(
                        p.operation() + ": 'values' has more than " + MAX_CELLS + " cells; split the write");
            }
            rows.add(row);
        }
        return rows;
    }

    private List<String> columns(Params p, String range, String spreadsheetId) {
        List<String> columns = p.strings("columns");
        if (!columns.isEmpty()) {
            return columns;
        }
        if (!p.bool("header", false)) {
            throw new GoogleWorkspaceException(p.operation()
                    + ": 'values' is a list of maps, which needs the column order: give 'columns', or set"
                    + " 'header' to true to use the header row (row 1) of the sheet");
        }
        int bang = range.lastIndexOf('!');
        String headerRange = (bang >= 0 ? range.substring(0, bang + 1) : "") + "1:1";
        GoogleHttp.Response response = http.json(
                "GET",
                valuesUri(p.operation(), spreadsheetId, headerRange, "", Map.of("majorDimension", "ROWS")),
                null,
                true);
        List<List<Object>> values = new ArrayList<>();
        if (response.json().get("values") instanceof List<?> rows) {
            for (Object row : rows) {
                if (row instanceof List<?> cells) {
                    values.add(new ArrayList<>(cells));
                }
            }
        }
        if (values.isEmpty() || values.get(0).isEmpty()) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": 'header' is true but row 1 of the range's sheet has no header row");
        }
        List<String> names = new ArrayList<>();
        for (Object cell : values.get(0)) {
            names.add(cell == null ? "" : cell.toString().trim());
        }
        // validates blank and duplicate names with the same messages as reading
        records(p.operation(), List.of(values.get(0)));
        return names;
    }

    private static Object cell(String operation, int row, Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
            return value instanceof CharSequence ? value.toString() : value;
        }
        if (value instanceof TemporalAccessor) {
            return value.toString();
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        throw new GoogleWorkspaceException(operation + ": entry " + (row + 1) + " has a cell of unsupported type "
                + Params.typeName(value) + "; use text, numbers, booleans or dates");
    }

    private static String choice(Params p, String name, Set<String> allowed, String defaultValue) {
        String value = p.string(name);
        if (value == null) {
            return defaultValue;
        }
        if (!allowed.contains(value)) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter '" + name + "' must be one of " + new TreeSet<>(allowed));
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
