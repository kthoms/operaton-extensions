/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.util.regex.Pattern;

/** Column naming for messages and for documents without a header row. */
final class Columns {

    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_ .-]{0,59}");

    private Columns() {}

    /** The spreadsheet-style name of a 0-based column index: A, B, ... Z, AA, AB, ... */
    static String letters(int index) {
        StringBuilder name = new StringBuilder();
        int n = index;
        do {
            name.insert(0, (char) ('A' + n % 26));
            n = n / 26 - 1;
        } while (n >= 0);
        return name.toString();
    }

    /**
     * A column for a message: its letter and, when the header looks like an identifier, the header. Headers are
     * document content that ends up in stored incident messages, so anything else is left out.
     */
    static String describe(int index, String header) {
        if (header != null && SAFE_NAME.matcher(header).matches()) {
            return "column %s ('%s')".formatted(letters(index), header);
        }
        return "column " + letters(index);
    }

    /** A header for a message: the header when it looks like an identifier, else a placeholder. */
    static String safeHeader(String header) {
        return SAFE_NAME.matcher(header).matches() ? header : "<other>";
    }
}
