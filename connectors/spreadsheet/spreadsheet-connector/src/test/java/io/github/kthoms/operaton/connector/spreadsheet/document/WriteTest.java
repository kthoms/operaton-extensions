/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.cells;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.Document;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.WriteRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/** Writing CSV and XLSX, read back with the connector's reader and with POI directly. */
class WriteTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static Map<String, Object> row(Object... keyValues) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            row.put((String) keyValues[i], keyValues[i + 1]);
        }
        return row;
    }

    private static WriteRequest csv(List<Map<String, Object>> rows) {
        return WriteRequest.of(Format.CSV, rows);
    }

    private static WriteRequest with(
            WriteRequest base,
            List<String> columns,
            Map<String, String> mapping,
            boolean header,
            Charset charset,
            boolean bom,
            char delimiter,
            boolean escape) {
        return new WriteRequest(
                base.format(), base.rows(), columns, mapping, header, charset, bom, delimiter, base.sheet(), escape);
    }

    private static String text(Document document, Charset charset) {
        return new String(document.bytes(), charset);
    }

    @Test
    void writesCsvWithQuotingAndNulls() {
        Document document = SERVICE.write(csv(List.of(
                row("sku", "A-1", "name", "Widget, large", "qty", 3, "price", new BigDecimal("9.90"), "ok", true),
                row("sku", "A-2", "name", "Say \"hi\"", "qty", null, "price", 2.5, "ok", false))));

        assertThat(text(document, StandardCharsets.UTF_8))
                .isEqualTo("sku,name,qty,price,ok\r\n"
                        + "A-1,\"Widget, large\",3,9.90,true\r\n"
                        + "A-2,\"Say \"\"hi\"\"\",,2.5,false\r\n");
        assertThat(document.rows()).isEqualTo(2);
    }

    @Test
    void csvRoundTripsThroughTheReader() {
        List<Map<String, Object>> rows = List.of(
                row(
                        "id",
                        1,
                        "note",
                        "a\nb",
                        "when",
                        LocalDate.of(2026, 5, 17),
                        "at",
                        LocalDateTime.of(2026, 5, 17, 9, 8, 7)),
                row("id", 2, "note", "", "when", null, "at", null));
        Document document = SERVICE.write(csv(rows));

        var read = SERVICE.read(
                document.bytes(),
                new ReadRequest(
                        Format.CSV,
                        true,
                        null,
                        Map.of(),
                        Map.of("id", ColumnType.INTEGER, "when", ColumnType.DATE, "at", ColumnType.DATETIME),
                        StandardCharsets.UTF_8,
                        ',',
                        null,
                        null,
                        '.'));
        assertThat(read.rows().get(0))
                .containsEntry("id", 1L)
                .containsEntry("note", "a\nb")
                .containsEntry("when", LocalDate.of(2026, 5, 17))
                .containsEntry("at", LocalDateTime.of(2026, 5, 17, 9, 8, 7));
        assertThat(read.rows().get(1)).containsEntry("note", null).containsEntry("when", null);
    }

    @Test
    void columnsSelectAndOrderTheKeysAndHeaderMappingRenamesThem() {
        List<Map<String, Object>> rows = List.of(row("a", 1, "b", 2, "c", 3), row("a", 4, "c", 6));
        WriteRequest request = with(
                csv(rows), List.of("c", "a"), Map.of("c", "Total"), true, StandardCharsets.UTF_8, false, ';', false);

        assertThat(text(SERVICE.write(request), StandardCharsets.UTF_8)).isEqualTo("Total;a\r\n3;1\r\n6;4\r\n");
        assertThat(text(
                        SERVICE.write(
                                with(csv(rows), null, Map.of(), false, StandardCharsets.UTF_8, false, ',', false)),
                        StandardCharsets.UTF_8))
                .isEqualTo("1,2,3\r\n4,,6\r\n");
    }

    @Test
    void escapesFormulasOnlyWhenAskedTo() {
        List<Map<String, Object>> rows = List.of(
                row("v", "=SUM(A1)"), row("v", "+1"), row("v", "-2"), row("v", "@cmd"), row("v", "safe"), row("v", -5));
        String plain = text(SERVICE.write(csv(rows)), StandardCharsets.UTF_8);
        assertThat(plain).contains("=SUM(A1)\r\n").contains("@cmd");

        String escaped = text(
                SERVICE.write(with(csv(rows), null, Map.of(), true, StandardCharsets.UTF_8, false, ',', true)),
                StandardCharsets.UTF_8);
        assertThat(escaped)
                .isEqualTo("v\r\n'=SUM(A1)\r\n'+1\r\n'-2\r\n'@cmd\r\nsafe\r\n-5\r\n"); // numbers are not text: -5 stays
    }

    @Test
    void writesAByteOrderMarkOnRequestAndHonoursTheCharset() {
        List<Map<String, Object>> rows = List.of(row("name", "Ärztin"));
        byte[] bom = SERVICE.write(with(csv(rows), null, Map.of(), true, StandardCharsets.UTF_8, true, ',', false))
                .bytes();
        assertThat(bom).startsWith((byte) 0xEF, (byte) 0xBB, (byte) 0xBF);

        byte[] latin1 = SERVICE.write(
                        with(csv(rows), null, Map.of(), true, StandardCharsets.ISO_8859_1, false, ',', false))
                .bytes();
        assertThat(latin1).contains((byte) 0xC4); // Ä as one byte
        assertThat(new String(latin1, StandardCharsets.ISO_8859_1)).contains("Ärztin");
    }

    @Test
    void aCharacterTheCharsetCannotEncodeFailsInsteadOfBecomingAQuestionMark() {
        List<Map<String, Object>> rows = List.of(row("price", "5 €"));

        assertThatThrownBy(() -> SERVICE.write(
                        with(csv(rows), null, Map.of(), true, StandardCharsets.ISO_8859_1, false, ',', false)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("cannot be written as CSV in the charset ISO-8859-1")
                .hasMessageContaining("UnmappableCharacterException");
    }

    @Test
    void writesZoneAwareTimesAsIsoInCsvAndUtcInXlsx() {
        Instant instant = Instant.parse("2026-01-02T03:04:05Z");
        List<Map<String, Object>> rows = List.of(row(
                "i",
                instant,
                "o",
                OffsetDateTime.of(2026, 1, 2, 4, 4, 5, 0, ZoneOffset.ofHours(1)),
                "d",
                Date.from(instant)));

        assertThat(text(SERVICE.write(csv(rows)), StandardCharsets.UTF_8))
                .isEqualTo("i,o,d\r\n2026-01-02T03:04:05Z,2026-01-02T04:04:05+01:00,2026-01-02T03:04:05Z\r\n");

        byte[] xlsx = SERVICE.write(WriteRequest.of(Format.XLSX, rows)).bytes();
        List<List<Object>> cells = cells(xlsx);
        double expected = DateUtil.getExcelDate(LocalDateTime.of(2026, 1, 2, 3, 4, 5));
        assertThat(cells.get(1)).containsExactly(expected, expected, expected);
    }

    @Test
    void writesXlsxWithTypedCellsAndABoldHeader() throws IOException {
        List<Map<String, Object>> rows = List.of(
                row(
                        "name",
                        "Widget",
                        "qty",
                        3,
                        "price",
                        new BigDecimal("9.5"),
                        "ok",
                        true,
                        "day",
                        LocalDate.of(2026, 3, 1)),
                row("name", "Gadget", "qty", null, "price", 0.1, "ok", false, "day", null));
        WriteRequest request = new WriteRequest(
                Format.XLSX,
                rows,
                null,
                Map.of("qty", "Quantity"),
                true,
                StandardCharsets.UTF_8,
                false,
                ',',
                "Items",
                false);

        byte[] xlsx = SERVICE.write(request).bytes();

        List<List<Object>> cells = cells(xlsx);
        assertThat(cells.get(0)).containsExactly("name", "Quantity", "price", "ok", "day");
        assertThat(cells.get(1))
                .containsExactly(
                        "Widget",
                        3.0,
                        9.5,
                        true,
                        DateUtil.getExcelDate(LocalDate.of(2026, 3, 1).atStartOfDay()));
        assertThat(cells.get(2)).containsExactly("Gadget", null, 0.1, false);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(workbook.getSheetAt(0).getSheetName()).isEqualTo("Items");
            assertThat(workbook.getFontAt(workbook.getSheetAt(0)
                                    .getRow(0)
                                    .getCell(0)
                                    .getCellStyle()
                                    .getFontIndex())
                            .getBold())
                    .isTrue();
            assertThat(workbook.getSheetAt(0)
                            .getRow(1)
                            .getCell(4)
                            .getCellStyle()
                            .getDataFormatString())
                    .isEqualTo("yyyy-mm-dd");
        }
        // and the reader gets it back with natural types
        var read = SERVICE.read(
                xlsx,
                new ReadRequest(
                        Format.XLSX,
                        true,
                        null,
                        Map.of(),
                        Map.of("day", ColumnType.DATE),
                        StandardCharsets.UTF_8,
                        ',',
                        "Items",
                        null,
                        '.'));
        assertThat(read.rows().get(0))
                .containsEntry("Quantity", 3L)
                .containsEntry("price", 9.5)
                .containsEntry("day", LocalDate.of(2026, 3, 1));
    }

    @Test
    void xlsxWritesTextThatLooksLikeAFormulaAsItIsEvenWhenEscapingIsRequested() {
        List<Map<String, Object>> rows = List.of(row("v", "=1+1"));

        assertThat(cells(SERVICE.write(WriteRequest.of(Format.XLSX, rows)).bytes())
                        .get(1))
                .containsExactly("=1+1");
        WriteRequest escaping = new WriteRequest(
                Format.XLSX, rows, null, Map.of(), true, StandardCharsets.UTF_8, false, ',', "S", true);
        // an XLSX text cell is never evaluated, so the apostrophe would only corrupt the data
        assertThat(cells(SERVICE.write(escaping).bytes()).get(1)).containsExactly("=1+1");
    }

    @Test
    void xlsxRefusesNumbersItCannotHoldExactly() {
        assertThatThrownBy(() -> SERVICE.write(WriteRequest.of(Format.XLSX, List.of(row("n", 9_007_199_254_740_993L)))))
                .hasMessage(
                        "Row 1 of 'rows', column A ('n'): the value is a number that an XLSX number cell cannot hold"
                                + " exactly (about 15 significant digits); pass it as text");
        assertThatThrownBy(() -> SERVICE.write(
                        WriteRequest.of(Format.XLSX, List.of(row("n", new BigDecimal("0.1234567890123456789"))))))
                .hasMessageContaining("cannot hold exactly");
        assertThatThrownBy(() ->
                        SERVICE.write(WriteRequest.of(Format.XLSX, List.of(row("d", LocalDate.of(1850, 1, 1))))))
                .hasMessageContaining("before 1 March 1900");
        // CSV has no such limit
        assertThat(text(SERVICE.write(csv(List.of(row("n", 9_007_199_254_740_993L)))), StandardCharsets.UTF_8))
                .contains("9007199254740993");
    }

    @Test
    void invalidInputFailsLoudly() {
        assertThatThrownBy(() -> SERVICE.write(csv(List.of(row("o", new Object())))))
                .hasMessageContaining(
                        "Row 1 of 'rows', column A ('o'): the value has the unsupported type java.lang.Object");
        assertThatThrownBy(() -> SERVICE.write(csv(List.of(row("d", Double.NaN)))))
                .hasMessageContaining("is not a finite number");
        assertThatThrownBy(() -> SERVICE.write(csv(List.of()))).hasMessageContaining("There is no column to write");
        Map<Object, Object> badKey = Map.of(1, "x");
        assertThatThrownBy(() -> SERVICE.write(WriteRequest.of(Format.CSV, List.of(badKey))))
                .hasMessage("Row 1 of 'rows' has a key that is not a string");
        assertThatThrownBy(() -> SERVICE.write(with(
                        csv(List.of(row("a", 1))),
                        List.of("a", "a"),
                        Map.of(),
                        true,
                        StandardCharsets.UTF_8,
                        false,
                        ',',
                        false)))
                .hasMessageContaining("Parameter 'columns' must be distinct");
        assertThatThrownBy(() -> SERVICE.write(with(
                        csv(List.of(row("a", 1))),
                        null,
                        Map.of("zz", "Z"),
                        true,
                        StandardCharsets.UTF_8,
                        false,
                        ',',
                        false)))
                .hasMessageContaining("names the key 'zz'");
        WriteRequest badSheet = new WriteRequest(
                Format.XLSX,
                List.of(row("a", 1)),
                null,
                Map.of(),
                true,
                StandardCharsets.UTF_8,
                false,
                ',',
                "a/b",
                false);
        assertThatThrownBy(() -> SERVICE.write(badSheet)).hasMessageContaining("not a valid sheet name");
    }

    @Test
    void writeLimitsApply() {
        SpreadsheetService small = new SpreadsheetService(new Settings(200, 2, 2, 5, 1024, 10));

        assertThatThrownBy(() -> small.write(csv(List.of(row("a", 1), row("a", 2), row("a", 3)))))
                .hasMessage("There are more than 2 rows to write (maxRows)");
        assertThatThrownBy(() -> small.write(csv(List.of(row("a", 1, "b", 2, "c", 3)))))
                .hasMessage("There are more than 2 columns to write (maxColumns)");
        assertThatThrownBy(() -> small.write(csv(List.of(row("a", "123456")))))
                .hasMessage("Row 1 of 'rows', column A ('a'): the value has more than 5 characters (maxCellLength)");
        SpreadsheetService tiny = new SpreadsheetService(new Settings(10, 100, 10, 100, 1024, 10));
        assertThatThrownBy(() -> tiny.write(csv(List.of(row("a", "0123456789")))))
                .hasMessageContaining("larger than the limit of 10 bytes");
    }
}
