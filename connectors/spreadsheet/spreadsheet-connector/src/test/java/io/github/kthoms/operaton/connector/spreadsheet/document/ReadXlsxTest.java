/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.ordersWorkbook;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.part;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.withPart;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.xlsx;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.zipOfZeros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadResult;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Reading XLSX files, including files built to hurt the reader. */
class ReadXlsxTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static ReadRequest request(String sheet, Map<String, ColumnType> types, Map<String, String> mapping) {
        return new ReadRequest(Format.XLSX, true, null, mapping, types, StandardCharsets.UTF_8, ',', sheet, null, '.');
    }

    @Test
    void readsNaturalTypesOfTheFirstSheet() {
        ReadResult result = SERVICE.read(ordersWorkbook(), request(null, Map.of(), Map.of()));

        assertThat(result.sheet()).contains("Orders");
        assertThat(result.headers()).containsExactly("Order", "Customer", "Amount", "Paid", "Shipped", "Zip", "Double");
        assertThat(result.rows()).hasSize(3); // the blank row is skipped
        Map<String, Object> first = result.rows().get(0);
        assertThat(first.get("Order")).isEqualTo("O-1");
        assertThat(first.get("Amount")).isEqualTo(12.5);
        assertThat(first.get("Paid")).isEqualTo(true);
        assertThat(first.get("Shipped")).isEqualTo(LocalDateTime.of(2026, 3, 1, 0, 0));
        assertThat(first.get("Zip")).isEqualTo(1234L);
        assertThat(first.get("Double")).isEqualTo(25L); // the cached result of the formula C2*2
        Map<String, Object> second = result.rows().get(1);
        assertThat(second.get("Amount")).isEqualTo(7L); // integral numbers become Long
        assertThat(second.get("Shipped")).isEqualTo(LocalDateTime.of(2026, 3, 2, 14, 30, 5));
        assertThat(result.rows().get(2).get("Amount")).isNull();
        assertThat(result.rows().get(2).get("Paid")).isNull();
    }

    @Test
    void readsTypedColumnsAndTheDisplayedTextOfNumbers() {
        ReadResult result = SERVICE.read(
                ordersWorkbook(),
                request(
                        "Orders",
                        Map.of(
                                "Amount", ColumnType.DECIMAL,
                                "Shipped", ColumnType.DATETIME,
                                "Zip", ColumnType.STRING,
                                "Paid", ColumnType.STRING),
                        Map.of("Order", "orderId")));

        Map<String, Object> first = result.rows().get(0);
        assertThat(first.get("orderId")).isEqualTo("O-1");
        assertThat(first.get("Amount")).isEqualTo(new BigDecimal("12.5"));
        assertThat(first.get("Shipped")).isEqualTo(LocalDateTime.of(2026, 3, 1, 0, 0));
        assertThat(first.get("Zip")).isEqualTo("01234"); // as Excel shows it, with the leading zero
        assertThat(first.get("Paid")).isEqualTo("true");
    }

    @Test
    void aTimeOfDayInADateColumnFails() {
        assertThatThrownBy(() ->
                        SERVICE.read(ordersWorkbook(), request(null, Map.of("Shipped", ColumnType.DATE), Map.of())))
                .hasMessage("Row 3, column E ('Shipped'): the value is a date with a time of day; use the column type"
                        + " DATETIME (column type DATE)");
    }

    @Test
    void aNumberThatIsNotAnIntegerFailsAnIntegerColumn() {
        assertThatThrownBy(() ->
                        SERVICE.read(ordersWorkbook(), request(null, Map.of("Amount", ColumnType.INTEGER), Map.of())))
                .hasMessageContaining("Row 2, column C ('Amount'): the value is not an integer");
    }

    @Test
    void selectsASheetByName() {
        ReadResult result = SERVICE.read(ordersWorkbook(), request("Second", Map.of(), Map.of()));

        assertThat(result.sheet()).contains("Second");
        assertThat(result.rows()).containsExactly(Map.of("a", "x", "b", "y"));
        assertThatThrownBy(() -> SERVICE.read(ordersWorkbook(), request("Nope", Map.of(), Map.of())))
                .hasMessageContaining("no sheet 'Nope'")
                .hasMessageContaining("[Orders, Second]");
    }

    @Test
    void anErrorCellFails() {
        byte[] file = xlsx(workbook -> {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("a");
            Cell cell = sheet.createRow(1).createCell(0);
            cell.setCellFormula("1/0");
            workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
            assertThat(cell.getCachedFormulaResultType()).isEqualTo(CellType.ERROR);
        });

        assertThatThrownBy(() -> SERVICE.read(file, request(null, Map.of(), Map.of())))
                .hasMessage("Row 2, column A holds an error value");
    }

    @Test
    void aFormulaWithoutAComputedValueFailsInsteadOfReadingZero() {
        byte[] file = xlsx(workbook -> {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("a");
            sheet.createRow(1).createCell(0).setCellFormula("1+1"); // never evaluated, so no cached value
        });

        assertThatThrownBy(() -> SERVICE.read(file, request(null, Map.of(), Map.of())))
                .hasMessageContaining("Row 2, column A holds a formula without a computed value");
    }

    @Test
    void notAnXlsxFileFailsWithoutParsingIt() {
        assertThatThrownBy(() -> SERVICE.read(utf8("a,b\n1,2\n"), request(null, Map.of(), Map.of())))
                .hasMessageContaining("not an XLSX file");
        byte[] legacy = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0, 0, 0};
        assertThatThrownBy(() -> SERVICE.read(legacy, request(null, Map.of(), Map.of())))
                .hasMessageContaining("legacy XLS file or an encrypted XLSX");
        // a ZIP archive that is not an OOXML package
        assertThatThrownBy(() -> SERVICE.read(zipOfZeros(1, 10), request(null, Map.of(), Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as XLSX");
    }

    @Test
    void aZipBombIsRejectedByTheDecompressedSizeLimit() {
        // 5 MiB of zeros compress to a few KiB
        byte[] bomb = zipOfZeros(1, 5 * 1024 * 1024);
        assertThat(bomb.length).isLessThan(20_000);
        SpreadsheetService strict = new SpreadsheetService(
                new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 100, 10, 100, 1024 * 1024, 10));

        assertThatThrownBy(() -> strict.read(bomb, request(null, Map.of(), Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The XLSX file is larger than 1048576 bytes after decompression (maxUncompressedBytes)");
    }

    @Test
    void anArchiveWithTooManyPartsIsRejected() {
        byte[] manyParts = zipOfZeros(11, 10);
        SpreadsheetService strict = new SpreadsheetService(
                new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 100, 10, 100, 1024 * 1024, 10));

        assertThatThrownBy(() -> strict.read(manyParts, request(null, Map.of(), Map.of())))
                .hasMessage("The XLSX file has more than 10 parts (maxZipEntries)");
    }

    @Test
    void entityExpansionInAnXmlPartIsNotExpanded() {
        String bomb = """
                <?xml version="1.0"?>
                <!DOCTYPE lolz [
                  <!ENTITY lol "lol">
                  <!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
                  <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
                  <!ENTITY lol4 "&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;">
                ]>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1" t="inlineStr"><is><t>&lol4;</t></is></c></row></sheetData></worksheet>
                """;
        byte[] file = withPart(ordersWorkbook(), "xl/worksheets/sheet1.xml", bomb);

        long start = System.nanoTime();
        assertThatThrownBy(() -> SERVICE.read(file, request(null, Map.of(), Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as XLSX")
                .satisfies(
                        e -> assertThat(e.getCause()).isInstanceOf(SpreadsheetOperationException.LibraryFailure.class));
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(10_000);
    }

    @Test
    void externalEntitiesAreNotResolved() {
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE s [ <!ENTITY secret SYSTEM "file:///etc/hosts"> ]>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>
                <row r="1"><c r="A1" t="inlineStr"><is><t>&secret;</t></is></c></row></sheetData></worksheet>
                """;
        byte[] file = withPart(ordersWorkbook(), "xl/worksheets/sheet1.xml", xxe);

        assertThatThrownBy(() -> SERVICE.read(file, request(null, Map.of(), Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as XLSX")
                .satisfies(
                        e -> assertThat(e.getCause()).isInstanceOf(SpreadsheetOperationException.LibraryFailure.class));
    }

    /** The parts POI parses with its XML parsers; a DOCTYPE in any of them must stop the read. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "xl/worksheets/sheet1.xml",
                "xl/sharedStrings.xml",
                "xl/workbook.xml",
                "xl/styles.xml",
                "[Content_Types].xml"
            })
    void aDoctypeDeclarationInAnyXmlPartStopsTheRead(String part) {
        String original = part(ordersWorkbook(), part);
        int prologEnd = original.indexOf("?>") + 2;
        String doctype = "<!DOCTYPE x [ <!ENTITY secret SYSTEM \"file:///etc/hosts\">"
                + " <!ENTITY lol \"lol\"> <!ENTITY lol2 \"&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;\"> ]>";
        byte[] file = withPart(
                ordersWorkbook(), part, original.substring(0, prologEnd) + doctype + original.substring(prologEnd));

        assertThatThrownBy(() -> SERVICE.read(file, request(null, Map.of(), Map.of())))
                .as("a DOCTYPE in %s", part)
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as XLSX")
                .satisfies(
                        e -> assertThat(e.getCause()).isInstanceOf(SpreadsheetOperationException.LibraryFailure.class));
    }

    @Test
    void anExternalEntityInTheSharedStringsIsNotResolved() {
        byte[] oneString = xlsx(
                workbook -> workbook.createSheet("S").createRow(0).createCell(0).setCellValue("a"));
        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE sst [ <!ENTITY secret SYSTEM "file:///etc/hosts"> ]>
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="1" uniqueCount="1">
                <si><t>&secret;</t></si></sst>
                """;
        byte[] file = withPart(oneString, "xl/sharedStrings.xml", xxe);

        assertThatThrownBy(() -> SERVICE.read(file, request(null, Map.of(), Map.of())))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be read as XLSX");
    }

    @Test
    void aMissingSheetDoesNotQuoteSheetNamesThatDoNotLookLikeIdentifiers() {
        byte[] file = xlsx(workbook -> {
            workbook.createSheet("Ünsafe <script> name")
                    .createRow(0)
                    .createCell(0)
                    .setCellValue("a");
            workbook.createSheet("Safe_Name").createRow(0).createCell(0).setCellValue("a");
        });

        assertThatThrownBy(() -> SERVICE.read(file, request("Nope", Map.of(), Map.of())))
                .hasMessage("The workbook has no sheet 'Nope' (parameter 'sheet'); its sheets: [<other>, Safe_Name]");
    }

    @Test
    void rowColumnAndCellLimitsApply() {
        SpreadsheetService small = new SpreadsheetService(new Settings(1024 * 1024, 2, 3, 5, 10 * 1024 * 1024, 100));
        byte[] file = xlsx(workbook -> {
            Sheet sheet = workbook.createSheet("S");
            for (int r = 0; r < 4; r++) {
                sheet.createRow(r).createCell(0).setCellValue(r == 0 ? "a" : "v" + r);
            }
        });
        assertThatThrownBy(() -> small.read(file, request(null, Map.of(), Map.of())))
                .hasMessage("The sheet has more than 2 rows (maxRows)");

        byte[] wide = xlsx(workbook -> {
            Row row = workbook.createSheet("S").createRow(0);
            for (int c = 0; c < 4; c++) {
                row.createCell(c).setCellValue("h" + c);
            }
        });
        assertThatThrownBy(() -> small.read(wide, request(null, Map.of(), Map.of())))
                .hasMessage("Row 1 has more than 3 columns (maxColumns)");

        byte[] longCell = xlsx(workbook -> {
            Sheet sheet = workbook.createSheet("S");
            sheet.createRow(0).createCell(0).setCellValue("a");
            sheet.createRow(1).createCell(0).setCellValue("123456");
        });
        assertThatThrownBy(() -> small.read(longCell, request(null, Map.of(), Map.of())))
                .hasMessage("Row 2, column A has more than 5 characters (maxCellLength)");
    }
}
