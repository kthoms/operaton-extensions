/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PushbackReader;
import java.io.Writer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.List;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;

/** Reads and writes CSV (RFC 4180 quoting) with an explicit charset that fails on bytes it cannot map. */
final class CsvCodec {

    private static final int BYTE_ORDER_MARK = 0xFEFF;

    private CsvCodec() {}

    /**
     * Reads every non-blank record. A leading byte order mark is dropped; bytes that are invalid in the charset fail
     * instead of being replaced. Empty fields (no characters at all) are {@code null}.
     */
    static List<RawRow> read(byte[] bytes, Charset charset, char delimiter, Settings settings) {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        CSVFormat format = format(delimiter);
        List<RawRow> rows = new ArrayList<>();
        CellBudget budget = new CellBudget(settings.maxCells());
        try (PushbackReader reader =
                new PushbackReader(new InputStreamReader(new ByteArrayInputStream(bytes), decoder), 1)) {
            int first = reader.read();
            if (first != -1 && first != BYTE_ORDER_MARK) {
                reader.unread(first);
            }
            try (CSVParser parser = format.parse(reader)) {
                for (CSVRecord record : parser) {
                    Cancellation.check(Cancellation.CSV_ROWS);
                    long number = record.getRecordNumber();
                    if (record.size() > settings.maxColumns()) {
                        throw new SpreadsheetOperationException("Row %d has more than %d columns (maxColumns)"
                                .formatted(number, settings.maxColumns()));
                    }
                    budget.take(record.size());
                    List<Object> cells = new ArrayList<>(record.size());
                    for (int c = 0; c < record.size(); c++) {
                        String value = record.get(c);
                        if (value.length() > settings.maxCellLength()) {
                            throw new SpreadsheetOperationException(
                                    "Row %d, column %s has more than %d characters (maxCellLength)"
                                            .formatted(number, Columns.letters(c), settings.maxCellLength()));
                        }
                        cells.add(value.isEmpty() ? null : value);
                    }
                    RawRow row = new RawRow(Math.toIntExact(number), cells);
                    if (row.isBlank()) {
                        continue;
                    }
                    rows.add(row);
                    if (rows.size() > settings.maxRows() + 1L) {
                        throw new SpreadsheetOperationException(
                                "The document has more than %d rows (maxRows)".formatted(settings.maxRows()));
                    }
                }
            }
        } catch (SpreadsheetOperationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // the parser reports I/O and decoding failures wrapped in an UncheckedIOException
            Throwable original = e instanceof java.io.UncheckedIOException wrapped ? wrapped.getCause() : e;
            throw SpreadsheetOperationException.libraryFailure(
                    "The document cannot be read as CSV in the charset %s".formatted(charset.name()), original);
        }
        return rows;
    }

    /** Writes the table, one list of cells per row; a cell is {@code null} (empty) or the text to print. */
    static byte[] write(List<List<String>> table, Charset charset, boolean byteOrderMark, char delimiter) {
        CharsetEncoder encoder = charset.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (Writer writer = new OutputStreamWriter(out, encoder);
                CSVPrinter printer = new CSVPrinter(writer, format(delimiter))) {
            if (byteOrderMark) {
                writer.write(BYTE_ORDER_MARK);
            }
            for (List<String> row : table) {
                printer.printRecord(row);
            }
        } catch (IOException | RuntimeException e) {
            throw SpreadsheetOperationException.libraryFailure(
                    "The rows cannot be written as CSV in the charset %s".formatted(charset.name()), e);
        }
        return out.toByteArray();
    }

    private static CSVFormat format(char delimiter) {
        return CSVFormat.DEFAULT
                .builder()
                .setDelimiter(delimiter)
                .setQuote('"')
                .setIgnoreEmptyLines(true)
                .setRecordSeparator("\r\n")
                .get();
    }
}
