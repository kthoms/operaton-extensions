/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Builds real {@code .xlsx} files with Apache POI. A row is an array: {@code null} leaves a cell
 * blank, a {@code String} is text (one starting with {@code FORMULA:} becomes a formula), a {@code
 * Number}, {@code Boolean} or {@code LocalDateTime} is stored as such.
 */
public final class Workbooks {

    private Workbooks() {}

    /** A workbook with one sheet named {@code sheetName}. */
    public static byte[] sheet(String sheetName, Object[]... rows) {
        return sheets(new String[] {sheetName}, new Object[][][] {rows});
    }

    /** As {@link #sheet}, but formulas are not evaluated, so the file holds no cached results. */
    public static byte[] sheetWithoutCachedResults(String sheetName, Object[]... rows) {
        return build(new String[] {sheetName}, new Object[][][] {rows}, false);
    }

    /** A time-only cell (formatted hh:mm) in a one-row sheet. */
    public static byte[] sheetWithTimeCell(String sheetName, double fractionOfDay) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle style = workbook.createCellStyle();
            style.setDataFormat(workbook.getCreationHelper().createDataFormat().getFormat("hh:mm"));
            Sheet sheet = workbook.createSheet(sheetName);
            sheet.createRow(0).createCell(0).setCellValue("when");
            sheet.getRow(0).createCell(1).setCellValue("result");
            Row row = sheet.createRow(1);
            Cell cell = row.createCell(0);
            cell.setCellValue(fractionOfDay);
            cell.setCellStyle(style);
            row.createCell(1).setCellValue("x");
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A workbook with several sheets, in order. */
    public static byte[] sheets(String[] names, Object[][][] rowsPerSheet) {
        return build(names, rowsPerSheet, true);
    }

    private static byte[] build(String[] names, Object[][][] rowsPerSheet, boolean evaluate) {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CreationHelper helper = workbook.getCreationHelper();
            CellStyle dateStyle = workbook.createCellStyle();
            dateStyle.setDataFormat(helper.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            for (int s = 0; s < names.length; s++) {
                Sheet sheet = workbook.createSheet(names[s]);
                Object[][] rows = rowsPerSheet[s];
                for (int r = 0; r < rows.length; r++) {
                    if (rows[r] == null) {
                        continue;
                    }
                    Row row = sheet.createRow(r);
                    for (int c = 0; c < rows[r].length; c++) {
                        Object value = rows[r][c];
                        if (value == null) {
                            continue;
                        }
                        Cell cell = row.createCell(c);
                        if (value instanceof String text && text.startsWith("FORMULA:")) {
                            cell.setCellFormula(text.substring("FORMULA:".length()));
                        } else if (value instanceof String text) {
                            cell.setCellValue(text);
                        } else if (value instanceof Number number) {
                            cell.setCellValue(number.doubleValue());
                        } else if (value instanceof Boolean flag) {
                            cell.setCellValue(flag);
                        } else if (value instanceof LocalDateTime date) {
                            cell.setCellValue(date);
                            cell.setCellStyle(dateStyle);
                        } else {
                            throw new IllegalArgumentException("unsupported cell value " + value);
                        }
                    }
                }
            }
            if (evaluate && names.length > 0) {
                workbook.getCreationHelper().createFormulaEvaluator().evaluateAll();
            }
            workbook.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static InputStream stream(byte[] xlsx) {
        return new ByteArrayInputStream(xlsx);
    }

    /** The eligibility and discount table of the tests and of the example: tier and amount to discount. */
    public static byte[] discountTable() {
        return sheet(
                "discount",
                new Object[] {"tier", "amount", "discount"},
                new Object[] {"gold", ">=1000", 0.15},
                new Object[] {"gold", "<1000", 0.1},
                new Object[] {"silver", ">=1000", 0.08},
                new Object[] {"silver", "<1000", 0.05},
                new Object[] {"standard", ">=5000", 0.03},
                new Object[] {"standard", "<5000", 0});
    }
}
