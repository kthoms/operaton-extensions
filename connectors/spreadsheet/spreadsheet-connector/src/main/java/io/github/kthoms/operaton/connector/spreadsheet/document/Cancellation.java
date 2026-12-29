/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.util.function.Consumer;

/**
 * The cooperative stop of a read: the parse timeout (or closing the service) interrupts the parse thread, and the
 * loops of the read call {@link #check} per row (and per inflated chunk) so that a read that has been given up stops
 * instead of running on. Writing has no check: it is bounded before any work starts.
 */
final class Cancellation {

    /** The row loop of the CSV codec. */
    static final String CSV_ROWS = "csv-rows";

    /** The chunk loop that inflates the parts of an XLSX file. */
    static final String ZIP_CHUNKS = "zip-chunks";

    /** The row loop of the XLSX codec. */
    static final String XLSX_ROWS = "xlsx-rows";

    /** The loop that turns raw rows into maps. */
    static final String ASSEMBLE_ROWS = "assemble-rows";

    /**
     * Test seam: sees the name of every check site that is reached; {@code null} in production. It is static, which
     * is safe because Surefire runs the tests of this module one after the other in one JVM (no parallel or fork
     * configuration in {@code parent/pom.xml} or the module poms, no {@code junit-platform.properties}); a test that
     * sets it resets it in a {@code finally}.
     */
    static volatile Consumer<String> observer;

    private Cancellation() {}

    /** The read was cancelled because its thread was interrupted. */
    static final class Cancelled extends SpreadsheetOperationException {

        private static final long serialVersionUID = 1L;

        Cancelled() {
            super("The read was cancelled (parse-timeout elapsed, the call was interrupted or the service was closed)");
        }
    }

    /**
     * @param site the loop that checks; one of the constants of this class
     * @throws SpreadsheetOperationException when the current thread was interrupted (the call gave up)
     */
    static void check(String site) {
        Consumer<String> seen = observer;
        if (seen != null) {
            seen.accept(site);
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new Cancelled();
        }
    }
}
