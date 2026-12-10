/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.xlsx;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.zipOfZeros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.Document;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadResult;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.WriteRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.junit.jupiter.api.Test;

/** Exact limit boundaries (limit passes, limit + 1 fails), hostile and degenerate files, and large writes. */
class BoundaryAndAdversarialTest {

    private static final int MIB = 1024 * 1024;

    private static ReadRequest xlsxRequest(Map<String, ColumnType> types) {
        return new ReadRequest(Format.XLSX, true, null, Map.of(), types, StandardCharsets.UTF_8, ',', null, null, '.');
    }

    private static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            row.put((String) keyValues[i], keyValues[i + 1]);
        }
        return row;
    }

    private static WriteRequest write(Format format, List<Map<String, Object>> rows, boolean escape) {
        return new WriteRequest(
                format, rows, null, Map.of(), true, StandardCharsets.UTF_8, false, ',', "Sheet1", escape);
    }

    // ---- zip bomb guard: exactly at the limit passes the guard, one byte more fails ----

    @Test
    void decompressedSizeExactlyAtTheLimitPassesTheGuardAndOneByteMoreFailsIt() {
        SpreadsheetService strict =
                new SpreadsheetService(new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 100, 10, 100, MIB, 10));

        // at the limit the size guard lets the archive through; it is then rejected for what it is, not for its size
        assertThatThrownBy(() -> strict.read(zipOfZeros(1, MIB), xlsxRequest(Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageNotContaining("maxUncompressedBytes");
        assertThatThrownBy(() -> strict.read(zipOfZeros(1, MIB + 1), xlsxRequest(Map.of())))
                .hasMessage("The XLSX file is larger than 1048576 bytes after decompression (maxUncompressedBytes)");
    }

    @Test
    void theLimitIsTheSumOverAllPartsNotPerPart() {
        SpreadsheetService strict =
                new SpreadsheetService(new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 100, 10, 100, 1000, 10));

        assertThatThrownBy(() -> strict.read(zipOfZeros(3, 334), xlsxRequest(Map.of())))
                .hasMessageContaining("maxUncompressedBytes");
        assertThatThrownBy(() -> strict.read(zipOfZeros(2, 500), xlsxRequest(Map.of())))
                .hasMessageNotContaining("maxUncompressedBytes");
    }

    @Test
    void partCountExactlyAtTheLimitPassesTheGuard() {
        SpreadsheetService strict =
                new SpreadsheetService(new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 100, 10, 100, MIB, 10));

        assertThatThrownBy(() -> strict.read(zipOfZeros(10, 10), xlsxRequest(Map.of())))
                .hasMessageNotContaining("maxZipEntries");
        assertThatThrownBy(() -> strict.read(zipOfZeros(11, 10), xlsxRequest(Map.of())))
                .hasMessage("The XLSX file has more than 10 parts (maxZipEntries)");
    }

    @Test
    void anEmptyZipArchiveAndAZeroByteXlsxFailLoudly() {
        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(new byte[0], xlsxRequest(Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("not an XLSX file");
        // the end-of-central-directory record of an empty archive
        byte[] emptyZip = {'P', 'K', 5, 6, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(emptyZip, xlsxRequest(Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("not an XLSX file");
    }

    // ---- row, column, cell and document limits: exactly the limit is accepted ----

    @Test
    void csvAtExactlyEveryLimitIsAcceptedAndOneMoreFails() {
        // 3 columns, 3 data rows, 5 characters per cell, 40 bytes
        SpreadsheetService small = new SpreadsheetService(new Settings(40, 3, 3, 5, MIB, 10));
        ReadRequest request = ReadRequest.of(Format.CSV);
        String exact = "a,b,c\n12345,1,2\n3,4,5\n6,7,8\n";
        assertThat(exact.length()).isLessThanOrEqualTo(40);

        ReadResult result = small.read(utf8(exact), request);
        assertThat(result.rows()).hasSize(3);
        assertThat(result.rows().get(0).get("a")).isEqualTo("12345");

        assertThatThrownBy(() -> small.read(utf8("a,b,c\n123456,1,2\n"), request))
                .hasMessage("Row 2, column A has more than 5 characters (maxCellLength)");
        assertThatThrownBy(() -> small.read(utf8("a,b,c,d\n"), request))
                .hasMessage("Row 1 has more than 3 columns (maxColumns)");
        assertThatThrownBy(() -> small.read(utf8(exact + "9,9,9\n"), request)) // 4 data rows, and 42 bytes
                .hasMessageContaining("(max");
    }

    @Test
    void csvDocumentSizeExactlyAtTheLimitIsAccepted() {
        SpreadsheetService small = new SpreadsheetService(new Settings(8, 10, 10, 10, MIB, 10));

        assertThat(small.read(utf8("a,b\n1,2\n"), ReadRequest.of(Format.CSV)).rows())
                .hasSize(1); // exactly 8 bytes
        assertThatThrownBy(() -> small.read(utf8("a,b\n1,2\n\n"), ReadRequest.of(Format.CSV)))
                .hasMessage("The document is larger than the limit of 8 bytes (maxDocumentBytes)");
    }

    @Test
    void xlsxAtExactlyTheRowColumnAndCellLimitsIsAccepted() {
        SpreadsheetService small = new SpreadsheetService(new Settings(MIB, 2, 3, 5, 10 * MIB, 100));
        byte[] file = xlsx(workbook -> {
            Sheet sheet = workbook.createSheet("S");
            Row head = sheet.createRow(0);
            for (int c = 0; c < 3; c++) {
                head.createCell(c).setCellValue("h" + c);
            }
            for (int r = 1; r <= 2; r++) {
                sheet.createRow(r).createCell(0).setCellValue("12345");
            }
        });

        ReadResult result = small.read(file, xlsxRequest(Map.of()));

        assertThat(result.rows()).hasSize(2);
        assertThat(result.headers()).containsExactly("h0", "h1", "h2");
    }

    // ---- degenerate files ----

    @Test
    void anEmptyCsvFileFailsAsHavingNoHeaderRow() {
        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(new byte[0], ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("no header row");
    }

    @Test
    void aHeaderOnlyCsvFileYieldsNoRowsButItsHeaders() {
        ReadResult result = SpreadsheetService.withDefaults().read(utf8("a,b\n"), ReadRequest.of(Format.CSV));

        assertThat(result.headers()).containsExactly("a", "b");
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void aHeaderOnlyXlsxFileYieldsNoRowsButItsHeaders() {
        byte[] file = xlsx(workbook -> {
            Row head = workbook.createSheet("S").createRow(0);
            head.createCell(0).setCellValue("a");
            head.createCell(1).setCellValue("b");
        });

        ReadResult result = SpreadsheetService.withDefaults().read(file, xlsxRequest(Map.of()));

        assertThat(result.headers()).containsExactly("a", "b");
        assertThat(result.rows()).isEmpty();
    }

    @Test
    void anEmptyXlsxSheetFailsAsHavingNoHeaderRow() {
        byte[] file = xlsx(workbook -> workbook.createSheet("S"));

        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(file, xlsxRequest(Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("no header row");
    }

    @Test
    void aWorkbookWithoutSheetsFailsLoudly() {
        byte[] file = xlsx(workbook -> {
            workbook.createSheet("S");
            workbook.removeSheetAt(0);
        });

        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(file, xlsxRequest(Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class);
    }

    @Test
    void blankAndWhitespaceOnlyHeadersAndDuplicatesAreRejectedInXlsxToo() {
        byte[] duplicate = xlsx(workbook -> {
            Row head = workbook.createSheet("S").createRow(0);
            head.createCell(0).setCellValue("a");
            head.createCell(1).setCellValue("a");
        });
        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(duplicate, xlsxRequest(Map.of())))
                .hasMessageContaining("duplicate header");

        byte[] gap = xlsx(workbook -> {
            Row head = workbook.createSheet("S").createRow(0);
            head.createCell(0).setCellValue("a");
            head.createCell(2).setCellValue("c");
            workbook.getSheet("S").createRow(1).createCell(0).setCellValue("x");
        });
        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(gap, xlsxRequest(Map.of())))
                .hasMessageContaining("empty header in column B");
    }

    @Test
    void aByteOrderMarkDoesNotBecomePartOfTheFirstHeaderEvenWithQuotes() {
        byte[] bytes = "﻿\"a\",b\n1,2\n".getBytes(StandardCharsets.UTF_8);

        ReadResult result = SpreadsheetService.withDefaults().read(bytes, ReadRequest.of(Format.CSV));

        assertThat(result.headers()).containsExactly("a", "b");
        assertThat(result.rows().get(0)).containsEntry("a", "1");
    }

    @Test
    void truncatedMultibyteUtf8AtTheEndOfAFileFailsInsteadOfBecomingAReplacementCharacter() {
        byte[] bytes = {'a', '\n', (byte) 0xE2, (byte) 0x82}; // a euro sign cut after two of its three bytes

        assertThatThrownBy(() -> SpreadsheetService.withDefaults().read(bytes, ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as CSV");
    }

    // ---- date cells: the 1904 date system ----

    @Test
    void datesInA1904WorkbookAreReadAsTheDatesTheFileShows() {
        byte[] plain = xlsx(workbook -> {
            CellStyle date = workbook.createCellStyle();
            date.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd"));
            CellStyle dateTime = workbook.createCellStyle();
            dateTime.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            Sheet sheet = workbook.createSheet("S");
            Row head = sheet.createRow(0);
            head.createCell(0).setCellValue("d");
            head.createCell(1).setCellValue("t");
            Row data = sheet.createRow(1);
            Cell d = data.createCell(0);
            d.setCellValue(44_575d); // 2026-01-15 in the 1904 system (46037 in the 1900 system)
            d.setCellStyle(date);
            Cell t = data.createCell(1);
            t.setCellValue(44_575d + 8.5 / 24);
            t.setCellStyle(dateTime);
        });

        byte[] file = with1904(plain);
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook check =
                new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(file))) {
            assertThat(check.isDate1904()).as("the fixture is a 1904 workbook").isTrue();
            assertThat(check.getSheetAt(0)
                            .getRow(1)
                            .getCell(0)
                            .getLocalDateTimeCellValue()
                            .toLocalDate())
                    .as("POI itself")
                    .isEqualTo(LocalDate.of(2026, 1, 15));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        ReadResult result = SpreadsheetService.withDefaults()
                .read(file, xlsxRequest(Map.of("d", ColumnType.DATE, "t", ColumnType.DATETIME)));

        assertThat(result.rows().get(0).get("d")).isEqualTo(LocalDate.of(2026, 1, 15));
        assertThat(result.rows().get(0).get("t")).isEqualTo(LocalDateTime.of(2026, 1, 15, 8, 30));
    }

    /** The XLSX file with {@code date1904="true"} in the workbook properties (POI writes {@code "false"} and offers no setter). */
    private static byte[] with1904(byte[] xlsx) {
        try (java.util.zip.ZipInputStream in =
                        new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(xlsx));
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(out)) {
            java.util.zip.ZipEntry entry;
            boolean patched = false;
            while ((entry = in.getNextEntry()) != null) {
                zip.putNextEntry(new java.util.zip.ZipEntry(entry.getName()));
                if (entry.getName().equals("xl/workbook.xml")) {
                    String xml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    assertThat(xml).contains("date1904=\"false\"");
                    zip.write(xml.replace("date1904=\"false\"", "date1904=\"true\"")
                            .getBytes(StandardCharsets.UTF_8));
                    patched = true;
                } else {
                    in.transferTo(zip);
                }
                zip.closeEntry();
            }
            zip.finish();
            assertThat(patched).isTrue();
            return out.toByteArray();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // ---- escapeFormulas: every trigger character, CSV and XLSX, header and body ----

    @Test
    void everyFormulaTriggerCharacterIsEscapedInCsvAndSurvivesTheRoundTrip() {
        List<Map<String, Object>> rows = List.of(
                row("v", "=1"),
                row("v", "+1"),
                row("v", "-1"),
                row("v", "@1"),
                row("v", "\t1"),
                row("v", "\r1"),
                row("v", "a=b"),
                row("v", " =1"));

        Document csv = SpreadsheetService.withDefaults().write(write(Format.CSV, rows, true));
        ReadResult back = SpreadsheetService.withDefaults().read(csv.bytes(), ReadRequest.of(Format.CSV));

        List<Object> values = new ArrayList<>();
        back.rows().forEach(r -> values.add(r.get("v")));
        assertThat(new String(csv.bytes(), StandardCharsets.UTF_8)).contains("\"'\r1\"");
        // text with a leading space or an inner = is not a formula trigger
        assertThat(values).containsExactly("'=1", "'+1", "'-1", "'@1", "'\t1", "'\r1", "a=b", " =1");
    }

    @Test
    void formulaEscapingCoversCsvHeadersAndLeavesXlsxAlone() {
        List<Map<String, Object>> rows = List.of(row("=cmd", "@x", "ok", "+y"));

        Document csv = SpreadsheetService.withDefaults().write(write(Format.CSV, rows, true));
        ReadResult csvBack = SpreadsheetService.withDefaults().read(csv.bytes(), ReadRequest.of(Format.CSV));
        assertThat(csvBack.headers()).containsExactly("'=cmd", "ok");
        assertThat(csvBack.rows().get(0)).containsEntry("'=cmd", "'@x").containsEntry("ok", "'+y");

        // XLSX text is never evaluated as a formula: escaping must not touch it, even when requested
        Document xlsx = SpreadsheetService.withDefaults().write(write(Format.XLSX, rows, true));
        ReadResult back = SpreadsheetService.withDefaults().read(xlsx.bytes(), xlsxRequest(Map.of()));
        assertThat(back.headers()).containsExactly("=cmd", "ok");
        assertThat(back.rows().get(0)).containsEntry("=cmd", "@x").containsEntry("ok", "+y");
    }

    // ---- large writes ----

    @Test
    void aLargeCsvWriteRoundTripsEveryRow() {
        int count = 50_000;
        List<Map<String, Object>> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(row("id", i, "text", "row \"" + i + "\", with comma"));
        }

        Document doc = SpreadsheetService.withDefaults().write(write(Format.CSV, rows, false));
        ReadResult back = SpreadsheetService.withDefaults().read(doc.bytes(), ReadRequest.of(Format.CSV));

        assertThat(doc.rows()).isEqualTo(count);
        assertThat(back.rows()).hasSize(count);
        assertThat(back.rows().get(count - 1)).containsEntry("id", String.valueOf(count - 1));
        assertThat(back.rows().get(7)).containsEntry("text", "row \"7\", with comma");
    }

    @Test
    void aLargeXlsxWriteRoundTripsEveryRow() {
        int count = 10_000;
        List<Map<String, Object>> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(row("id", i, "text", "t" + i));
        }

        Document doc = SpreadsheetService.withDefaults().write(write(Format.XLSX, rows, false));
        ReadResult back =
                SpreadsheetService.withDefaults().read(doc.bytes(), xlsxRequest(Map.of("id", ColumnType.INTEGER)));

        assertThat(doc.rows()).isEqualTo(count);
        assertThat(back.rows()).hasSize(count);
        assertThat(back.rows().get(count - 1))
                .containsEntry("id", (long) (count - 1))
                .containsEntry("text", "t9999");
    }

    @Test
    void writingExactlyTheRowLimitSucceedsAndOneMoreFails() {
        SpreadsheetService small = new SpreadsheetService(new Settings(MIB, 3, 2, 10, MIB, 10));

        assertThat(small.write(write(Format.CSV, List.of(row("a", 1), row("a", 2), row("a", 3)), false))
                        .rows())
                .isEqualTo(3);
        assertThat(small.write(write(Format.XLSX, List.of(row("a", 1), row("a", 2), row("a", 3)), false))
                        .rows())
                .isEqualTo(3);
        assertThatThrownBy(() -> small.write(
                        write(Format.XLSX, List.of(row("a", 1), row("a", 2), row("a", 3), row("a", 4)), false)))
                .hasMessage("There are more than 3 rows to write (maxRows)");
    }
}
