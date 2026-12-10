/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.ordersWorkbook;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.replaceBytes;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.xlsx;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.zipOfZeros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.junit.jupiter.api.Test;

/**
 * The ZIP guard and POI see the same archive (local file headers, bytes actually inflated), and the 1900 date system
 * edge: archives whose central directory disagrees with their local headers, duplicate parts, dates before March 1900.
 */
class XlsxArchiveTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static ReadRequest request() {
        return new ReadRequest(
                Format.XLSX, true, null, Map.of(), Map.of(), StandardCharsets.UTF_8, ',', null, null, '.');
    }

    private static final int CENTRAL_DIRECTORY_SIGNATURE = 0x02014b50;

    /** A copy of the archive whose central directory entries all declare {@code size} bytes of uncompressed data. */
    private static byte[] withDeclaredSizeInCentralDirectory(byte[] zip, long size) {
        byte[] copy = zip.clone();
        ByteBuffer buffer = ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN);
        int patched = 0;
        for (int i = 0; i + 46 <= copy.length; i++) {
            if (buffer.getInt(i) == CENTRAL_DIRECTORY_SIGNATURE) {
                buffer.putInt(i + 24, (int) size); // uncompressed size
                patched++;
            }
        }
        assertThat(patched).as("central directory entries patched").isPositive();
        return copy;
    }

    @Test
    void aCentralDirectoryThatUnderstatesTheSizeDoesNotHideAZipBomb() {
        byte[] bomb = zipOfZeros(1, 5 * 1024 * 1024);
        byte[] lying = withDeclaredSizeInCentralDirectory(bomb, 1);
        SpreadsheetService strict = new SpreadsheetService(
                new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 100, 10, 100, 1024 * 1024, 10));

        // sizes are counted from the bytes inflated, whatever any header declares
        assertThatThrownBy(() -> strict.read(lying, request()))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The XLSX file is larger than 1048576 bytes after decompression (maxUncompressedBytes)");
    }

    @Test
    void theCentralDirectoryIsNotConsultedSoItCannotMakeTheCheckAndTheParseDisagree() {
        byte[] workbook = ordersWorkbook();
        // the central directory names a part that the local headers do not have, and misnames the real ones
        byte[] disagreeing = replaceBytes(workbook, "xl/workbook.xml", "xl/WORKBOOK.xml");
        // the local headers carry the same name, so rename those back: only the central directory differs
        disagreeing = restoreLocalHeaderNames(disagreeing, "xl/WORKBOOK.xml", "xl/workbook.xml");

        ReadResult expected = SERVICE.read(workbook, request());
        ReadResult actual = SERVICE.read(disagreeing, request());

        assertThat(actual.rows()).isEqualTo(expected.rows());
        assertThat(actual.headers()).isEqualTo(expected.headers());
    }

    /** Renames the part in the local file headers only (signature 0x04034b50), leaving the central directory alone. */
    private static byte[] restoreLocalHeaderNames(byte[] zip, String from, String to) {
        byte[] copy = zip.clone();
        ByteBuffer buffer = ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN);
        byte[] needle = from.getBytes(StandardCharsets.UTF_8);
        byte[] replacement = to.getBytes(StandardCharsets.UTF_8);
        int renamed = 0;
        for (int i = 0; i + 30 + needle.length <= copy.length; i++) {
            if (buffer.getInt(i) == 0x04034b50
                    && java.util.Arrays.equals(copy, i + 30, i + 30 + needle.length, needle, 0, needle.length)) {
                System.arraycopy(replacement, 0, copy, i + 30, replacement.length);
                renamed++;
            }
        }
        assertThat(renamed).as("local headers renamed").isEqualTo(1);
        return copy;
    }

    @Test
    void twoPartsOfTheSameNameAreRejectedBecauseParsersWouldPickDifferentOnes() {
        byte[] two;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
                ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : new String[] {"a.xml", "b.xml"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            two = out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        byte[] duplicated = replaceBytes(two, "b.xml", "a.xml");

        assertThatThrownBy(() -> SERVICE.read(duplicated, request()))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The XLSX file has two parts of the same name, which is ambiguous");
    }

    // ---- 1900 ----

    private static byte[] dateWorkbook(double serial) {
        return xlsx(workbook -> {
            CellStyle style = workbook.createCellStyle();
            style.setDataFormat(workbook.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("d");
            Row data = sheet.createRow(1);
            Cell cell = data.createCell(0);
            cell.setCellValue(serial);
            cell.setCellStyle(style);
        });
    }

    @Test
    void aDateBeforeTheFirstOfMarch1900InA1900WorkbookFailsInsteadOfGuessing() {
        // serial 1 is 1 January 1900, serial 60 is the 29 February 1900 that never existed, 0.5 is noon without a date
        for (double serial : new double[] {1, 59, 60, 0.5}) {
            assertThatThrownBy(() -> SERVICE.read(dateWorkbook(serial), request()))
                    .as("serial %s", serial)
                    .isInstanceOf(SpreadsheetOperationException.class)
                    .hasMessage("Row 2, column A holds a time or a date before 1 March 1900, which Excel's 1900 date"
                            + " system does not represent reliably");
        }
    }

    @Test
    void theFirstOfMarch1900IsTheFirstDateThatIsRead() {
        ReadResult result = SERVICE.read(dateWorkbook(61), request());

        assertThat(result.rows().get(0).get("d")).isEqualTo(LocalDateTime.of(1900, 3, 1, 0, 0));
    }
}
