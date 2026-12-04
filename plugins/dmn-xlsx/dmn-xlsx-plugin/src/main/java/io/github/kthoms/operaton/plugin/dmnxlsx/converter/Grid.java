/*
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-dmn-xlsx (Apache-2.0)
 */

package io.github.kthoms.operaton.plugin.dmnxlsx.converter;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.usermodel.XSSFCell;

/** The non-empty rows of one worksheet with typed cell values, independent of Apache POI. */
final class Grid {

    /** Kind of a cell value. */
    enum Kind {
        TEXT,
        NUMBER,
        BOOLEAN,
        DATE_TIME
    }

    /**
     * A non-blank cell.
     *
     * @param column column letter
     * @param row 1-based row number
     * @param text the value as text: the string, the plain number, {@code true}/{@code false} or an
     *     ISO local date-time
     */
    record Value(String column, int columnIndex, int row, Kind kind, String text) {
        String coordinate() {
            return column + row;
        }
    }

    /** The non-blank cells of one row, in column order. */
    record Line(int row, List<Value> values) {
        Value at(int columnIndex) {
            for (Value value : values) {
                if (value.columnIndex() == columnIndex) {
                    return value;
                }
            }
            return null;
        }

        boolean isEmpty() {
            return values.isEmpty();
        }
    }

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final List<Line> lines;

    private Grid(List<Line> lines) {
        this.lines = lines;
    }

    /** Non-empty rows in sheet order. */
    List<Line> lines() {
        return lines;
    }

    static Grid read(Sheet sheet) {
        List<Line> lines = new ArrayList<>();
        for (Row row : sheet) {
            List<Value> values = new ArrayList<>();
            for (Cell cell : row) {
                Value value = value(sheet, cell);
                if (value != null) {
                    values.add(value);
                }
            }
            if (!values.isEmpty()) {
                lines.add(new Line(row.getRowNum() + 1, values));
            }
        }
        return new Grid(lines);
    }

    private static Value value(Sheet sheet, Cell cell) {
        String column = CellReference.convertNumToColString(cell.getColumnIndex());
        int row = cell.getRowIndex() + 1;
        if (cell.getCellType() == CellType.FORMULA
                && cell instanceof XSSFCell xssf
                && !xssf.getCTCell().isSetV()) {
            // without <v> POI reports a numeric 0 or an empty string, which would silently change the rule
            throw new XlsxConversionException("sheet '" + sheet.getSheetName() + "', cell " + column + row
                    + " holds the formula '" + cell.getCellFormula() + "' without a stored result;"
                    + " save the workbook in Excel or enter the value");
        }
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        switch (type) {
            case BLANK, _NONE:
                return null;
            case STRING:
                String text = cell.getStringCellValue();
                return text.isBlank() ? null : new Value(column, cell.getColumnIndex(), row, Kind.TEXT, text.strip());
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    if (cell.getNumericCellValue() < 1) {
                        throw new XlsxConversionException("sheet '" + sheet.getSheetName() + "', cell " + column + row
                                + " holds a time without a date, time-only cells are not supported;"
                                + " enter a date and time or the FEEL text =time(\"HH:mm:ss\")");
                    }
                    LocalDateTime date = cell.getLocalDateTimeCellValue();
                    return new Value(column, cell.getColumnIndex(), row, Kind.DATE_TIME, ISO.format(date));
                }
                return new Value(column, cell.getColumnIndex(), row, Kind.NUMBER, plain(cell.getNumericCellValue()));
            case BOOLEAN:
                return new Value(
                        column, cell.getColumnIndex(), row, Kind.BOOLEAN, Boolean.toString(cell.getBooleanCellValue()));
            case ERROR:
                throw new XlsxConversionException(
                        "sheet '" + sheet.getSheetName() + "', cell " + column + row + " holds the error "
                                + FormulaError.forInt(cell.getErrorCellValue()).getString());
            default:
                throw new XlsxConversionException("sheet '" + sheet.getSheetName() + "', cell " + column + row
                        + " has the unsupported cell type " + type);
        }
    }

    private static String plain(double number) {
        if (Double.isNaN(number) || Double.isInfinite(number)) {
            throw new XlsxConversionException("a cell holds the non-finite number " + number);
        }
        return java.math.BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }
}
