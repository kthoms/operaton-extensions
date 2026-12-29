/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Reads and writes XLSX with Apache POI. Reading is guarded against hostile files: the archive is inflated once, in
 * memory, while the number of parts and the total decompressed size are checked against the configured limits (per
 * call, not the JVM-wide static {@code ZipSecureFile} settings), and POI is handed those same inflated parts, so it
 * parses exactly what was checked. POI rejects DOCTYPE declarations in the XML parts, so entity expansion cannot
 * happen. What is bounded before POI builds its object model is the decompressed size; rows, columns, cells and cell
 * length are enforced while the model is walked, after it exists (see the README for the heap to plan for).
 */
final class XlsxCodec {

    private static final String DATE_FORMAT = "yyyy-mm-dd";
    private static final String DATETIME_FORMAT = "yyyy-mm-dd hh:mm:ss";
    /**
     * Excel's 1900 date system counts a 29 February 1900 that never existed, so serial numbers below 61 are not dates
     * a reader can trust; the first date that is the same in Excel and in the calendar is 1 March 1900 (serial 61).
     */
    private static final double FIRST_RELIABLE_SERIAL = 61;

    private static final LocalDateTime FIRST_RELIABLE_DATE = LocalDateTime.of(1900, 3, 1, 0, 0);

    private XlsxCodec() {}

    /** The rows of the selected sheet. */
    record Table(String sheet, List<RawRow> rows) {}

    /**
     * Reads one sheet.
     *
     * @param sheetName the sheet to read; {@code null} reads the first one
     */
    static Table read(byte[] bytes, String sheetName, Settings settings) {
        checkSignature(bytes);
        ScannedZip zip = ScannedZip.scan(bytes, settings);
        try (XSSFWorkbook workbook = new XSSFWorkbook(OPCPackage.open(zip))) {
            Sheet sheet = select(workbook, sheetName);
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            CellBudget budget = new CellBudget(settings.maxCells());
            boolean date1904 = workbook.isDate1904();
            List<RawRow> rows = new ArrayList<>();
            for (Row row : sheet) {
                Cancellation.check(Cancellation.XLSX_ROWS);
                int rowNumber = row.getRowNum() + 1;
                int width = row.getLastCellNum();
                if (width > settings.maxColumns()) {
                    throw new SpreadsheetOperationException(
                            "Row %d has more than %d columns (maxColumns)".formatted(rowNumber, settings.maxColumns()));
                }
                budget.take(Math.max(width, 0));
                List<Object> cells = new ArrayList<>(Math.max(width, 0));
                for (int c = 0; c < width; c++) {
                    Cell cell = row.getCell(c);
                    cells.add(
                            cell == null
                                    ? null
                                    : value(cell, cell.getCellType(), formatter, rowNumber, settings, date1904));
                }
                RawRow raw = new RawRow(rowNumber, cells);
                if (raw.isBlank()) {
                    continue;
                }
                rows.add(raw);
                if (rows.size() > settings.maxRows() + 1L) {
                    throw new SpreadsheetOperationException(
                            "The sheet has more than %d rows (maxRows)".formatted(settings.maxRows()));
                }
            }
            return new Table(checkedSheetName(sheet.getSheetName()), rows);
        } catch (SpreadsheetOperationException e) {
            throw e;
        } catch (InvalidFormatException | IOException | RuntimeException e) {
            throw SpreadsheetOperationException.libraryFailure("The document cannot be read as XLSX", e);
        }
    }

    /** The longest sheet name the XLSX format allows (ECMA-376; Excel and POI refuse longer names when writing). */
    static final int MAX_SHEET_NAME_LENGTH = 31;

    /**
     * The name of the sheet read, which becomes the string variable {@code spreadsheetSheet}. The format allows 31
     * characters and the connector stores the name as a plain string on that basis (CFG-9), so a crafted workbook with
     * a longer name is refused instead of stored unchecked.
     */
    private static String checkedSheetName(String name) {
        if (name.length() > MAX_SHEET_NAME_LENGTH) {
            throw new SpreadsheetOperationException(
                    "The sheet name has %d characters; the XLSX format allows at most %d"
                            .formatted(name.length(), MAX_SHEET_NAME_LENGTH));
        }
        return name;
    }

    private static void checkSignature(byte[] bytes) {
        if (bytes.length >= 4 && (bytes[0] & 0xFF) == 0xD0 && (bytes[1] & 0xFF) == 0xCF) {
            throw new SpreadsheetOperationException(
                    "The document is a legacy XLS file or an encrypted XLSX file; only unencrypted XLSX is supported");
        }
        if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K' || bytes[2] != 3 || bytes[3] != 4) {
            throw new SpreadsheetOperationException("The document is not an XLSX file (it is not a ZIP archive)");
        }
    }

    private static Sheet select(Workbook workbook, String sheetName) {
        if (workbook.getNumberOfSheets() == 0) {
            throw new SpreadsheetOperationException("The workbook has no sheet");
        }
        if (sheetName == null) {
            return workbook.getSheetAt(0);
        }
        Sheet sheet = workbook.getSheet(sheetName);
        if (sheet == null) {
            // sheet names are document content: only names that look like identifiers are quoted, like headers
            List<String> names = new ArrayList<>();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                names.add(Columns.safeHeader(workbook.getSheetName(i)));
            }
            throw new SpreadsheetOperationException(
                    "The workbook has no sheet '%s' (parameter 'sheet'); its sheets: %s".formatted(sheetName, names));
        }
        return sheet;
    }

    private static Object value(
            Cell cell, CellType type, DataFormatter formatter, int rowNumber, Settings settings, boolean date1904) {
        return switch (type) {
            case STRING -> {
                String text = cell.getStringCellValue();
                if (text.length() > settings.maxCellLength()) {
                    throw new SpreadsheetOperationException(
                            "Row %d, column %s has more than %d characters (maxCellLength)"
                                    .formatted(
                                            rowNumber,
                                            Columns.letters(cell.getColumnIndex()),
                                            settings.maxCellLength()));
                }
                yield text.isEmpty() ? null : text;
            }
            case NUMERIC -> {
                double number = cell.getNumericCellValue();
                String text = formatter.formatRawCellContents(
                        number,
                        cell.getCellStyle().getDataFormat(),
                        cell.getCellStyle().getDataFormatString());
                if (DateUtil.isCellDateFormatted(cell)) {
                    if (!date1904 && number < FIRST_RELIABLE_SERIAL) {
                        throw new SpreadsheetOperationException(
                                "Row %d, column %s holds a time or a date before 1 March 1900, which Excel's 1900 date system does not represent reliably"
                                        .formatted(rowNumber, Columns.letters(cell.getColumnIndex())));
                    }
                    yield new RawRow.Formatted(cell.getLocalDateTimeCellValue(), text);
                }
                yield new RawRow.Formatted(number, text);
            }
            case BOOLEAN -> cell.getBooleanCellValue();
            case BLANK, _NONE -> null;
            case FORMULA -> {
                if (cell instanceof XSSFCell xssf && !xssf.getCTCell().isSetV()) {
                    throw new SpreadsheetOperationException(
                            "Row %d, column %s holds a formula without a computed value; open and save the file in a spreadsheet application first"
                                    .formatted(rowNumber, Columns.letters(cell.getColumnIndex())));
                }
                yield value(cell, cell.getCachedFormulaResultType(), formatter, rowNumber, settings, date1904);
            }
            case ERROR ->
                throw new SpreadsheetOperationException("Row %d, column %s holds an error value"
                        .formatted(rowNumber, Columns.letters(cell.getColumnIndex())));
        };
    }

    /**
     * Writes one sheet.
     *
     * @param table the rows; a cell is {@code null}, {@link String}, {@link Boolean}, {@link BigDecimal},
     *     {@link LocalDate}, {@link LocalDateTime}, {@link Instant}, {@link OffsetDateTime} or {@link ZonedDateTime}
     * @param headerRow whether the first row is a header row, written in bold
     */
    static byte[] write(String sheetName, List<List<Object>> table, boolean headerRow) {
        try {
            WorkbookUtil.validateSheetName(sheetName);
        } catch (IllegalArgumentException e) {
            throw new SpreadsheetOperationException(
                    "Parameter 'sheet' is not a valid sheet name: " + e.getMessage(), e);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet(sheetName);
            CreationHelper helper = workbook.getCreationHelper();
            CellStyle dateStyle = style(workbook, helper.createDataFormat().getFormat(DATE_FORMAT), false);
            CellStyle dateTimeStyle = style(workbook, helper.createDataFormat().getFormat(DATETIME_FORMAT), false);
            CellStyle headerStyle = style(workbook, (short) 0, true);
            for (int r = 0; r < table.size(); r++) {
                Row row = sheet.createRow(r);
                List<Object> values = table.get(r);
                for (int c = 0; c < values.size(); c++) {
                    Object value = values.get(c);
                    if (value == null) {
                        continue;
                    }
                    Cell cell = row.createCell(c);
                    if (value instanceof String text) {
                        cell.setCellValue(text);
                        if (headerRow && r == 0) {
                            cell.setCellStyle(headerStyle);
                        }
                    } else if (value instanceof Boolean flag) {
                        cell.setCellValue(flag);
                    } else if (value instanceof BigDecimal number) {
                        cell.setCellValue(number.doubleValue());
                    } else if (value instanceof LocalDate date) {
                        cell.setCellValue(date.atStartOfDay());
                        cell.setCellStyle(dateStyle);
                    } else {
                        cell.setCellValue(utc(value));
                        cell.setCellStyle(dateTimeStyle);
                    }
                }
            }
            workbook.write(out);
        } catch (SpreadsheetOperationException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw SpreadsheetOperationException.libraryFailure("The rows cannot be written as XLSX", e);
        }
        return out.toByteArray();
    }

    private static CellStyle style(Workbook workbook, short format, boolean bold) {
        CellStyle style = workbook.createCellStyle();
        style.setDataFormat(format);
        if (bold) {
            Font font = workbook.createFont();
            font.setBold(true);
            style.setFont(font);
        }
        return style;
    }

    /** Whether an XLSX number cell holds the value exactly (about 15 significant digits). */
    static boolean holdsExactly(BigDecimal number) {
        double value = number.doubleValue();
        return Double.isFinite(value) && BigDecimal.valueOf(value).compareTo(number) == 0;
    }

    /** Whether Excel's 1900 date system holds the date reliably (from 1 March 1900, see {@link #FIRST_RELIABLE_SERIAL}). */
    static boolean representable(LocalDateTime value) {
        return !value.isBefore(FIRST_RELIABLE_DATE);
    }

    /** Zone-aware values are written as UTC date-times: Excel has no time zones. */
    static LocalDateTime utc(Object value) {
        if (value instanceof LocalDateTime local) {
            return local;
        }
        if (value instanceof Instant instant) {
            return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }
        if (value instanceof ZonedDateTime zoned) {
            return zoned.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }
        throw new IllegalStateException("not a date-time: " + value.getClass().getName());
    }
}
