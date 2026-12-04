/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

/** How a worksheet is read as a decision table. */
public enum Layout {

    /**
     * First row is the header: every column but the last is an input (header text is the input
     * expression), the last column is the output (header text is its name). Rule rows follow.
     */
    SIMPLE,

    /**
     * Like {@link #SIMPLE}, but the input and output columns are the ones listed in
     * {@link ConversionOptions#inputColumns()} and {@link ConversionOptions#outputColumns()}
     * (column letters, for example {@code A}); other columns are ignored.
     */
    STATIC,

    /**
     * Five header rows: row 1 marks columns {@code Input} or {@code Output}, row 2 holds labels, row 3
     * the expression language, row 4 the input expression or output name, row 5 the type reference.
     * Cell A5 holds the hit policy (for example {@code FIRST} or {@code COLLECT SUM}). Rule rows start
     * at row 6; the first column right of the last input or output column is the rule annotation.
     */
    ADVANCED
}
