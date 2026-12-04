/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Settings of one conversion.
 *
 * @param layout how the sheet is read; {@link Layout#STATIC} requires input and output columns, the
 *     other layouts reject them
 * @param inputColumns column letters of the inputs ({@link Layout#STATIC} only)
 * @param outputColumns column letters of the outputs ({@link Layout#STATIC} only)
 * @param historyTimeToLive ISO-8601 duration (or the number of days) set on the decision, or empty
 *     for none
 * @param sheet name of the worksheet to convert; {@code null} converts the first one
 * @param decisionId id (key) of the decision; {@code null} derives it from the sheet name
 */
public record ConversionOptions(
        Layout layout,
        Set<String> inputColumns,
        Set<String> outputColumns,
        String historyTimeToLive,
        String sheet,
        String decisionId) {

    /** History time to live of a decision when nothing else is configured (as the original project). */
    public static final String DEFAULT_HISTORY_TIME_TO_LIVE = "P180D";

    private static final Pattern COLUMN = Pattern.compile("[A-Z]{1,3}");

    public ConversionOptions {
        if (layout == null) {
            throw new IllegalArgumentException("layout must not be null");
        }
        inputColumns = normalise(inputColumns, "input");
        outputColumns = normalise(outputColumns, "output");
        if (layout == Layout.STATIC) {
            if (outputColumns.isEmpty()) {
                throw new IllegalArgumentException("layout STATIC requires at least one output column");
            }
            if (inputColumns.stream().anyMatch(outputColumns::contains)) {
                throw new IllegalArgumentException("a column cannot be input and output: " + inputColumns);
            }
        } else if (!inputColumns.isEmpty() || !outputColumns.isEmpty()) {
            throw new IllegalArgumentException(
                    "input and output columns are only allowed with layout STATIC, not " + layout);
        }
        if (historyTimeToLive == null) {
            throw new IllegalArgumentException("historyTimeToLive must not be null, use an empty string for none");
        }
        if (sheet != null && sheet.isBlank()) {
            throw new IllegalArgumentException("sheet must not be blank");
        }
        if (decisionId != null && !decisionId.matches("[A-Za-z_][A-Za-z0-9_.-]*")) {
            throw new IllegalArgumentException("decisionId is not a valid id (letters, digits, _ . -): " + decisionId);
        }
    }

    /** SIMPLE layout, first sheet, history time to live {@value #DEFAULT_HISTORY_TIME_TO_LIVE}. */
    public static ConversionOptions defaults() {
        return new ConversionOptions(Layout.SIMPLE, Set.of(), Set.of(), DEFAULT_HISTORY_TIME_TO_LIVE, null, null);
    }

    public ConversionOptions withLayout(Layout newLayout) {
        return new ConversionOptions(newLayout, inputColumns, outputColumns, historyTimeToLive, sheet, decisionId);
    }

    /** Switches to {@link Layout#STATIC} with the given column letters. */
    public ConversionOptions withColumns(Set<String> inputs, Set<String> outputs) {
        return new ConversionOptions(Layout.STATIC, inputs, outputs, historyTimeToLive, sheet, decisionId);
    }

    public ConversionOptions withHistoryTimeToLive(String ttl) {
        return new ConversionOptions(layout, inputColumns, outputColumns, ttl, sheet, decisionId);
    }

    public ConversionOptions withSheet(String sheetName) {
        return new ConversionOptions(layout, inputColumns, outputColumns, historyTimeToLive, sheetName, decisionId);
    }

    public ConversionOptions withDecisionId(String id) {
        return new ConversionOptions(layout, inputColumns, outputColumns, historyTimeToLive, sheet, id);
    }

    private static Set<String> normalise(Set<String> columns, String kind) {
        if (columns == null) {
            return Set.of();
        }
        Set<String> result = new LinkedHashSet<>();
        for (String column : columns) {
            String letters = column == null ? "" : column.trim().toUpperCase(java.util.Locale.ROOT);
            if (!COLUMN.matcher(letters).matches()) {
                throw new IllegalArgumentException(
                        "not a column letter (A, B, ..., AA): '" + column + "' in " + kind + " columns");
            }
            result.add(letters);
        }
        return java.util.Collections.unmodifiableSet(result);
    }
}
