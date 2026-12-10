/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * Converts a raw cell to the Java type of its column. Thread-safe: immutable. A failure carries a reason without the
 * cell value, the caller adds the row and column.
 */
final class CellConverter {

    /** A cell that does not fit its column type. */
    static final class ConversionException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        ConversionException(String message) {
            super(message, null, false, false);
        }
    }

    /** A number whose dots are thousands separators: 1.234 and -12.345.678,9, but not 1.5 or 12.34. */
    private static final Pattern GROUPED = Pattern.compile("[+-]?[1-9]\\d{0,2}(\\.\\d{3})+(,\\d*)?");

    private static final int MAX_SCALE = 1_000;
    private static final double MAX_EXACT_LONG = 9_007_199_254_740_992d;

    private final DateTimeFormatter dateFormat;
    private final char decimalSeparator;

    /**
     * @param dateFormat the pattern of {@code DATE} and {@code DATETIME} text; {@code null} for ISO-8601
     * @param decimalSeparator {@code '.'} or {@code ','}
     */
    CellConverter(DateTimeFormatter dateFormat, char decimalSeparator) {
        this.dateFormat = dateFormat;
        this.decimalSeparator = decimalSeparator;
    }

    /**
     * @param type the column type; {@code null} keeps the natural type of the cell: text stays text, an integral
     *     number becomes a {@code Long}, another number a {@code Double}
     */
    Object convert(Object raw, ColumnType type) {
        if (raw == null) {
            return null;
        }
        if (type == null) {
            return natural(raw);
        }
        return switch (type) {
            case STRING -> string(raw);
            case INTEGER -> integer(raw);
            case DECIMAL -> decimal(raw);
            case DOUBLE -> doubleValue(raw);
            case BOOLEAN -> bool(raw);
            case DATE -> date(raw);
            case DATETIME -> dateTime(raw);
        };
    }

    private static Object natural(Object raw) {
        if (raw instanceof RawRow.Formatted formatted) {
            if (formatted.value() instanceof Double number) {
                requireFinite(number);
                return isIntegral(number) ? (Object) (long) number.doubleValue() : number;
            }
            return formatted.value();
        }
        return raw;
    }

    private static String string(Object raw) {
        if (raw instanceof RawRow.Formatted formatted) {
            return formatted.text();
        }
        return raw.toString();
    }

    private long integer(Object raw) {
        if (raw instanceof RawRow.Formatted formatted && formatted.value() instanceof Double number) {
            requireFinite(number);
            if (!isIntegral(number)) {
                throw new ConversionException("is not an integer");
            }
            return (long) number.doubleValue();
        }
        BigDecimal number = parseDecimal(raw, "an integer");
        if (number.signum() != 0 && number.stripTrailingZeros().scale() > 0) {
            throw new ConversionException("is not an integer");
        }
        try {
            return number.longValueExact();
        } catch (ArithmeticException e) {
            throw new ConversionException("does not fit a long integer");
        }
    }

    private BigDecimal decimal(Object raw) {
        if (raw instanceof RawRow.Formatted formatted && formatted.value() instanceof Double number) {
            requireFinite(number);
            return BigDecimal.valueOf(number);
        }
        return parseDecimal(raw, "a number");
    }

    private double doubleValue(Object raw) {
        if (raw instanceof RawRow.Formatted formatted && formatted.value() instanceof Double number) {
            requireFinite(number);
            return number;
        }
        double value = parseDecimal(raw, "a number").doubleValue();
        requireFinite(value);
        return value;
    }

    private BigDecimal parseDecimal(Object raw, String expected) {
        if (!(raw instanceof String text)) {
            throw new ConversionException("is not " + expected);
        }
        String normalized = text.trim();
        if (decimalSeparator == ',') {
            if (normalized.indexOf('.') >= 0) {
                // a dot is a thousands separator or nothing: "1.5" must not become 15
                if (!GROUPED.matcher(normalized).matches()) {
                    throw new ConversionException(
                            "is not " + expected
                                    + " (with the decimal separator ',' a dot is accepted only as a thousands separator, in groups of three digits after a leading group without a leading zero)");
                }
                normalized = normalized.replace(".", "");
            }
            normalized = normalized.replace(',', '.');
        }
        try {
            BigDecimal number = new BigDecimal(normalized);
            if (Math.abs(number.scale()) > MAX_SCALE) {
                throw new ConversionException("has an exponent out of range");
            }
            return number;
        } catch (NumberFormatException e) {
            throw new ConversionException("is not " + expected);
        }
    }

    private static boolean bool(Object raw) {
        if (raw instanceof Boolean flag) {
            return flag;
        }
        if (raw instanceof String text) {
            String normalized = text.trim();
            if (normalized.equalsIgnoreCase("true")) {
                return true;
            }
            if (normalized.equalsIgnoreCase("false")) {
                return false;
            }
        }
        throw new ConversionException("is not true or false");
    }

    private LocalDate date(Object raw) {
        if (raw instanceof RawRow.Formatted formatted && formatted.value() instanceof LocalDateTime value) {
            if (!value.toLocalTime().equals(java.time.LocalTime.MIDNIGHT)) {
                throw new ConversionException("is a date with a time of day; use the column type DATETIME");
            }
            return value.toLocalDate();
        }
        if (raw instanceof String text) {
            try {
                return LocalDate.parse(text.trim(), dateFormat == null ? DateTimeFormatter.ISO_LOCAL_DATE : dateFormat);
            } catch (DateTimeParseException e) {
                throw new ConversionException(
                        "is not a date" + (dateFormat == null ? " (yyyy-MM-dd)" : " of the given dateFormat"));
            }
        }
        throw new ConversionException("is not a date");
    }

    private LocalDateTime dateTime(Object raw) {
        if (raw instanceof RawRow.Formatted formatted && formatted.value() instanceof LocalDateTime value) {
            return value;
        }
        if (raw instanceof String text) {
            try {
                return LocalDateTime.parse(
                        text.trim(), dateFormat == null ? DateTimeFormatter.ISO_LOCAL_DATE_TIME : dateFormat);
            } catch (DateTimeParseException e) {
                throw new ConversionException("is not a date-time"
                        + (dateFormat == null ? " (yyyy-MM-ddTHH:mm:ss)" : " of the given dateFormat"));
            }
        }
        throw new ConversionException("is not a date-time");
    }

    private static boolean isIntegral(Double number) {
        double value = number;
        return value == Math.rint(value) && Math.abs(value) <= MAX_EXACT_LONG;
    }

    private static void requireFinite(double number) {
        if (!Double.isFinite(number)) {
            throw new ConversionException("is not a finite number");
        }
    }
}
