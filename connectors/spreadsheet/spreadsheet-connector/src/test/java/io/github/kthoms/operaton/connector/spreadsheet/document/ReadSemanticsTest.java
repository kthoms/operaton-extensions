/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadResult;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** How cells are interpreted: dates, locales, decimal separators, blanks, line endings and the cell budget. */
class ReadSemanticsTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static ReadRequest csv(
            Map<String, ColumnType> types, String dateFormat, char decimalSeparator, Locale locale) {
        return new ReadRequest(
                Format.CSV,
                true,
                null,
                Map.of(),
                types,
                StandardCharsets.UTF_8,
                ',',
                null,
                dateFormat,
                decimalSeparator,
                locale);
    }

    private static Object cell(String text, ColumnType type, String dateFormat, char decimalSeparator) {
        ReadResult result = SERVICE.read(
                utf8("v\n" + text + "\n"), csv(Map.of("v", type), dateFormat, decimalSeparator, Locale.ENGLISH));
        return result.rows().get(0).get("v");
    }

    // ---- dates: strict, never moved to a valid day ----

    @ParameterizedTest
    @ValueSource(strings = {"31.02.2024", "31.04.2024", "29.02.2023", "30.02.2024", "00.01.2024", "15.13.2024"})
    void aDateThatDoesNotExistFailsInsteadOfMovingToTheLastDayOfTheMonth(String text) {
        assertThatThrownBy(() -> cell(text, ColumnType.DATE, "dd.MM.yyyy", '.'))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage(
                        "Row 2, column A ('v'): the value is not a date of the given dateFormat (column type DATE)");
    }

    @Test
    void realDatesOfACustomPatternAreRead() {
        assertThat(cell("29.02.2024", ColumnType.DATE, "dd.MM.yyyy", '.')).isEqualTo(LocalDate.of(2024, 2, 29));
        assertThat(cell("31.12.2023", ColumnType.DATE, "dd.MM.yyyy", '.')).isEqualTo(LocalDate.of(2023, 12, 31));
        assertThat(cell("1.2.2024", ColumnType.DATE, "d.M.yyyy", '.')).isEqualTo(LocalDate.of(2024, 2, 1));
        assertThat(cell("31.01.2024 23:59", ColumnType.DATETIME, "dd.MM.yyyy HH:mm", '.'))
                .isEqualTo(LocalDateTime.of(2024, 1, 31, 23, 59));
    }

    @Test
    void aDateTimeThatDoesNotExistFails() {
        assertThatThrownBy(() -> cell("31.04.2024 10:00", ColumnType.DATETIME, "dd.MM.yyyy HH:mm", '.'))
                .hasMessageContaining("is not a date-time of the given dateFormat");
    }

    @Test
    void quotedLettersOfThePatternAreKeptAndTheYearOfEraIsReadAsYear() {
        assertThat(cell("on 15.01.2026", ColumnType.DATE, "'on' dd.MM.yyyy", '.'))
                .isEqualTo(LocalDate.of(2026, 1, 15));
        assertThat(cell("15.01.26", ColumnType.DATE, "dd.MM.yy", '.')).isEqualTo(LocalDate.of(2026, 1, 15));
    }

    // ---- locale: month names do not depend on the JVM's default locale ----

    @Test
    void monthNamesAreEnglishByDefaultWhateverTheDefaultLocaleOfTheJvmIs() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertThat(cell("15 Jan 2026", ColumnType.DATE, "dd MMM yyyy", '.')).isEqualTo(LocalDate.of(2026, 1, 15));
            assertThat(cell("15 March 2026", ColumnType.DATE, "dd MMMM yyyy", '.'))
                    .isEqualTo(LocalDate.of(2026, 3, 15));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void theLocaleParameterSelectsTheLanguageOfMonthNames() {
        ReadResult result = SERVICE.read(
                utf8("v\n15 März 2026\n"), csv(Map.of("v", ColumnType.DATE), "dd MMMM yyyy", '.', Locale.GERMAN));
        assertThat(result.rows().get(0).get("v")).isEqualTo(LocalDate.of(2026, 3, 15));

        assertThatThrownBy(() -> SERVICE.read(
                        utf8("v\n15 März 2026\n"),
                        csv(Map.of("v", ColumnType.DATE), "dd MMMM yyyy", '.', Locale.ENGLISH)))
                .hasMessageContaining("is not a date of the given dateFormat");
    }

    // ---- decimal separator ----

    @ParameterizedTest
    @ValueSource(
            strings = {
                "0.125",
                "-0.125",
                "00.125",
                "1.5",
                "12.34",
                "1.23",
                "1.2345",
                "1.234.56",
                "1.234,5.6",
                ".5",
                "1..234",
                "1.234.",
                "12.3456,7"
            })
    void withACommaAsDecimalSeparatorADotThatIsNotAThousandsGroupFails(String text) {
        assertThatThrownBy(() -> cell("\"" + text + "\"", ColumnType.DECIMAL, null, ','))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessageContaining("is not a number")
                .hasMessageContaining("a dot is accepted only as a thousands separator");
    }

    @Test
    void withACommaAsDecimalSeparatorDotsInGroupsOfThreeAreThousandsSeparators() {
        assertThat(cell("\"1.234\"", ColumnType.DECIMAL, null, ',')).isEqualTo(new BigDecimal("1234"));
        assertThat(cell("\"1.234,5\"", ColumnType.DECIMAL, null, ',')).isEqualTo(new BigDecimal("1234.5"));
        assertThat(cell("\"-12.345.678,90\"", ColumnType.DECIMAL, null, ',')).isEqualTo(new BigDecimal("-12345678.90"));
        assertThat(cell("\"1,5\"", ColumnType.DECIMAL, null, ',')).isEqualTo(new BigDecimal("1.5"));
        assertThat(cell("\"1234,5\"", ColumnType.DECIMAL, null, ',')).isEqualTo(new BigDecimal("1234.5"));
        assertThat(cell("\"1.234\"", ColumnType.INTEGER, null, ',')).isEqualTo(1234L);
    }

    @Test
    void withADotAsDecimalSeparatorACommaIsNotAcceptedAtAll() {
        assertThatThrownBy(() -> cell("\"1,5\"", ColumnType.DECIMAL, null, '.'))
                .hasMessageContaining("is not a number");
        assertThat(cell("1.5", ColumnType.DECIMAL, null, '.')).isEqualTo(new BigDecimal("1.5"));
    }

    // ---- blank means empty ----

    @Test
    void aCellOfOnlyWhitespaceIsTextNotEmptyAndSoIsARowOfThem() {
        ReadResult result = SERVICE.read(utf8("a,b\n  , \n1,2\n,\n"), ReadRequest.of(Format.CSV));

        // the row of whitespace is a row (its cells are text), the row of empty fields is skipped
        assertThat(result.rows()).hasSize(2);
        assertThat(result.rows().get(0)).containsEntry("a", "  ").containsEntry("b", " ");
        assertThat(result.rows().get(1)).containsEntry("a", "1");
    }

    @Test
    void whitespaceInATypedColumnFailsLoudlyInsteadOfBecomingNull() {
        assertThatThrownBy(() -> cell("\"  \"", ColumnType.DECIMAL, null, '.')).hasMessageContaining("is not a number");
        // an empty field is null in the same column
        assertThat(SERVICE.read(utf8("v,w\n,x\n"), csv(Map.of("v", ColumnType.DECIMAL), null, '.', Locale.ENGLISH))
                        .rows()
                        .get(0)
                        .get("v"))
                .isNull();
    }

    // ---- line endings ----

    @Test
    void rfc4180InputWithCrlfLineEndingsIsRead() {
        ReadResult result = SERVICE.read(
                utf8("sku,name\r\nA-1,Widget\r\nA-2,\"multi\r\nline\"\r\n\r\nA-3,Last\r\n"),
                ReadRequest.of(Format.CSV));

        assertThat(result.headers()).containsExactly("sku", "name");
        assertThat(result.rows()).hasSize(3);
        assertThat(result.rows().get(0)).containsEntry("name", "Widget");
        assertThat(result.rows().get(1).get("name")).isEqualTo("multi\r\nline");
        assertThat(result.rows().get(2)).containsEntry("sku", "A-3").containsEntry("name", "Last");
    }

    @Test
    void lfOnlyAndCrOnlyInputAreRead() {
        assertThat(SERVICE.read(utf8("a,b\n1,2\n3,4"), ReadRequest.of(Format.CSV))
                        .rows())
                .hasSize(2);
        assertThat(SERVICE.read(utf8("a,b\r1,2\r3,4"), ReadRequest.of(Format.CSV))
                        .rows())
                .hasSize(2);
    }

    // ---- the cell budget ----

    @Test
    void theCellLimitCountsEveryCellOfAReadIncludingTheHeaderRow() {
        // 3 columns x 3 rows = 9 cells
        byte[] nine = utf8("a,b,c\n1,2,3\n4,5,6\n");
        SpreadsheetService exactly = new SpreadsheetService(new Settings(1 << 20, 100, 10, 100, 1 << 20, 10, 9));
        SpreadsheetService oneLess = new SpreadsheetService(new Settings(1 << 20, 100, 10, 100, 1 << 20, 10, 8));

        assertThat(exactly.read(nine, ReadRequest.of(Format.CSV)).rows()).hasSize(2);
        assertThatThrownBy(() -> oneLess.read(nine, ReadRequest.of(Format.CSV)))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The document has more than 8 cells (maxCells)");
    }

    @Test
    void shortRowsAreCountedAtTheWidthOfTheMapsBuiltFromThem() {
        // 7 cells are read, but four data rows become four maps of three entries each
        byte[] shortRows = utf8("a,b,c\n1\n2\n3\n4\n");
        SpreadsheetService service = new SpreadsheetService(new Settings(1 << 20, 100, 10, 100, 1 << 20, 10, 10));

        assertThatThrownBy(() -> service.read(shortRows, ReadRequest.of(Format.CSV)))
                .hasMessage("The document has more than 10 cells (maxCells)");
    }

    @Test
    void aWideSheetOfMostlyEmptyCellsIsStoppedByTheCellLimitBeforeTheMapsAreBuilt() {
        StringBuilder csv = new StringBuilder("c0");
        for (int c = 1; c < 500; c++) {
            csv.append(",c").append(c);
        }
        csv.append('\n');
        for (int r = 0; r < 10; r++) {
            csv.append("x").append(",".repeat(499)).append('\n');
        }
        SpreadsheetService service = new SpreadsheetService(new Settings(1 << 20, 100, 500, 100, 1 << 20, 10, 5_000));

        assertThatThrownBy(() -> service.read(utf8(csv.toString()), ReadRequest.of(Format.CSV)))
                .hasMessage("The document has more than 5000 cells (maxCells)");
    }

    // ---- what the limits may be set to ----

    @Test
    void theLimitsAreBoundedByWhatAnXlsxFileCanHold() {
        assertThat(new Settings(1, 1_048_575, 16_384, 32_767, 1, 1, 1)).isNotNull();
        assertThatThrownBy(() -> new Settings(1, 1_048_576, 1, 1, 1, 1, 1))
                .hasMessage("maxRows must be between 1 and 1048575, got 1048576");
        assertThatThrownBy(() -> new Settings(1, 1, 16_385, 1, 1, 1, 1)).hasMessageContaining("maxColumns");
        assertThatThrownBy(() -> new Settings(1, 1, 1, 32_768, 1, 1, 1))
                .hasMessage("maxCellLength must be between 1 and 32767, got 32768");
        assertThatThrownBy(() -> new Settings(1, 1, 1, 1, 1, 1, 0)).hasMessageContaining("maxCells");
        assertThat(Settings.defaults().maxCells()).isEqualTo(Settings.DEFAULT_MAX_CELLS);
    }

    @Test
    void headersOfTheResultAreAList() {
        assertThat(SERVICE.read(utf8("a,b\n1,2\n"), ReadRequest.of(Format.CSV)).headers())
                .isEqualTo(List.of("a", "b"));
    }
}
