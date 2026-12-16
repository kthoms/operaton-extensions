/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.part;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.withPart;
import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.xlsx;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.document.SpreadsheetService.ReadRequest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The sheet name is stored as the string variable {@code spreadsheetSheet} without a string-variable-limit, because
 * the format bounds it to 31 characters: a workbook whose XML names a longer sheet (POI refuses to write one, so the
 * part is edited) is refused, a name of exactly 31 characters is read.
 */
class SheetNameLengthTest {

    private static final SpreadsheetService SERVICE = SpreadsheetService.withDefaults();

    private static ReadRequest request() {
        return new ReadRequest(
                Format.XLSX, true, null, Map.of(), Map.of(), StandardCharsets.UTF_8, ',', null, null, '.');
    }

    private static byte[] workbookWithSheetName(String name) {
        byte[] workbook = xlsx(book -> {
            var sheet = book.createSheet("Data");
            sheet.createRow(0).createCell(0).setCellValue("id");
            sheet.createRow(1).createCell(0).setCellValue(1);
        });
        String xml = part(workbook, "xl/workbook.xml");
        assertThat(xml).contains("name=\"Data\"");
        return withPart(workbook, "xl/workbook.xml", xml.replace("name=\"Data\"", "name=\"" + name + "\""));
    }

    @Test
    void aSheetNameOfThirtyOneCharactersIsRead() {
        String name = "n".repeat(XlsxCodec.MAX_SHEET_NAME_LENGTH);

        assertThat(SERVICE.read(workbookWithSheetName(name), request()).sheet()).contains(name);
    }

    @Test
    void aSheetNameOfThirtyTwoCharactersIsRefused() {
        String name = "n".repeat(XlsxCodec.MAX_SHEET_NAME_LENGTH + 1);

        assertThatThrownBy(() -> SERVICE.read(workbookWithSheetName(name), request()))
                .isInstanceOf(SpreadsheetOperationException.class)
                .hasMessage("The sheet name has 32 characters; the XLSX format allows at most 31");
    }
}
