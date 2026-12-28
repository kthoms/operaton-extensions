/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery.internal;

import com.google.cloud.bigquery.QueryParameterValue;
import com.google.cloud.bigquery.StandardSQLTypeName;
import io.github.kthoms.operaton.connector.bigquery.BigqueryConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns the {@code parameters} map of a query call into BigQuery named query parameters. Every value is bound as a
 * parameter of the job, never written into the SQL text. The BigQuery type comes from the Java type of the value
 * (text, whole numbers, floating-point numbers, {@code BigDecimal}, booleans, {@code byte[]}, dates and times,
 * lists of one of these) or from an explicit {@code {type: "DATE", value: "2026-01-31"}} map. Not API.
 */
public final class QueryParameters {

    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,299}");

    private QueryParameters() {}

    /** The named parameters of a call; an empty map when the call has none. */
    public static Map<String, QueryParameterValue> of(String operation, Object parameters) {
        Map<String, QueryParameterValue> result = new LinkedHashMap<>();
        if (parameters == null) {
            return result;
        }
        if (!(parameters instanceof Map<?, ?> map)) {
            throw new BigqueryConnectorException(operation + ": parameter 'parameters' must be a map of query parameter"
                    + " names to values, was " + parameters.getClass().getSimpleName());
        }
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String name = String.valueOf(entry.getKey());
            if (!NAME.matcher(name).matches()) {
                throw new BigqueryConnectorException(operation + ": query parameter name '" + name
                        + "' must start with a letter or '_' and contain only letters, digits and '_'");
            }
            try {
                result.put(name, parameter(entry.getValue()));
            } catch (BigqueryConnectorException e) {
                throw new BigqueryConnectorException(
                        operation + ": query parameter '" + name + "': " + e.getMessage(), e);
            }
        }
        return result;
    }

    private static QueryParameterValue parameter(Object value) {
        if (value instanceof Map<?, ?> typed) {
            return explicit(typed);
        }
        if (value == null) {
            throw new BigqueryConnectorException(
                    "is null, and BigQuery needs a type for it: pass {type: \"STRING\", value: null} (or INT64, ...)");
        }
        if (value instanceof Collection<?> collection) {
            return array(new ArrayList<>(collection), null);
        }
        if (value instanceof Object[] array) {
            return array(Arrays.asList(array), null);
        }
        return scalar(value, inferred(value));
    }

    private static QueryParameterValue explicit(Map<?, ?> map) {
        if (map.size() != 2 || !map.containsKey("type") || !map.containsKey("value")) {
            throw new BigqueryConnectorException("a map value must have exactly the keys 'type' and 'value', was keys "
                    + map.keySet() + " (structs are not supported as query parameters)");
        }
        StandardSQLTypeName type = type(String.valueOf(map.get("type")));
        Object value = map.get("value");
        if (value instanceof Collection<?> collection) {
            return array(new ArrayList<>(collection), type);
        }
        if (value instanceof Object[] array) {
            return array(Arrays.asList(array), type);
        }
        return scalar(value, type);
    }

    private static QueryParameterValue array(List<?> elements, StandardSQLTypeName declared) {
        StandardSQLTypeName type = declared;
        if (type == null) {
            if (elements.isEmpty()) {
                throw new BigqueryConnectorException(
                        "is an empty list, and BigQuery needs the element type: pass {type: \"STRING\", value: []}");
            }
            type = inferred(elements.get(0));
        }
        List<QueryParameterValue> values = new ArrayList<>();
        for (Object element : elements) {
            if (element == null) {
                throw new BigqueryConnectorException("an array parameter must not contain null elements");
            }
            if (inferred(element) != type && declared == null) {
                throw new BigqueryConnectorException("an array parameter must have elements of one type, found " + type
                        + " and " + inferred(element));
            }
            values.add(scalar(element, type));
        }
        return QueryParameterValue.newBuilder()
                .setType(StandardSQLTypeName.ARRAY)
                .setArrayType(type)
                .setArrayValues(values)
                .build();
    }

    private static StandardSQLTypeName inferred(Object value) {
        if (value instanceof CharSequence || value instanceof Character) {
            return StandardSQLTypeName.STRING;
        }
        if (value instanceof Long
                || value instanceof Integer
                || value instanceof Short
                || value instanceof Byte
                || value instanceof BigInteger) {
            return StandardSQLTypeName.INT64;
        }
        if (value instanceof Double || value instanceof Float) {
            return StandardSQLTypeName.FLOAT64;
        }
        if (value instanceof BigDecimal) {
            return StandardSQLTypeName.NUMERIC;
        }
        if (value instanceof Boolean) {
            return StandardSQLTypeName.BOOL;
        }
        if (value instanceof byte[]) {
            return StandardSQLTypeName.BYTES;
        }
        if (value instanceof Instant || value instanceof OffsetDateTime || value instanceof Date) {
            return StandardSQLTypeName.TIMESTAMP;
        }
        if (value instanceof LocalDate) {
            return StandardSQLTypeName.DATE;
        }
        if (value instanceof LocalDateTime) {
            return StandardSQLTypeName.DATETIME;
        }
        if (value instanceof LocalTime) {
            return StandardSQLTypeName.TIME;
        }
        throw new BigqueryConnectorException(
                "has the unsupported type " + value.getClass().getName()
                        + "; use text, a number, a boolean, bytes, a date or time, a list of those, or"
                        + " {type, value}");
    }

    private static StandardSQLTypeName type(String name) {
        return switch (name.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "STRING" -> StandardSQLTypeName.STRING;
            case "INT64", "INTEGER" -> StandardSQLTypeName.INT64;
            case "FLOAT64", "FLOAT" -> StandardSQLTypeName.FLOAT64;
            case "NUMERIC" -> StandardSQLTypeName.NUMERIC;
            case "BIGNUMERIC" -> StandardSQLTypeName.BIGNUMERIC;
            case "BOOL", "BOOLEAN" -> StandardSQLTypeName.BOOL;
            case "BYTES" -> StandardSQLTypeName.BYTES;
            case "TIMESTAMP" -> StandardSQLTypeName.TIMESTAMP;
            case "DATE" -> StandardSQLTypeName.DATE;
            case "DATETIME" -> StandardSQLTypeName.DATETIME;
            case "TIME" -> StandardSQLTypeName.TIME;
            default ->
                throw new BigqueryConnectorException("has the unsupported type '" + name
                        + "'; supported: STRING, INT64, FLOAT64, NUMERIC, BIGNUMERIC, BOOL, BYTES, TIMESTAMP, DATE,"
                        + " DATETIME, TIME");
        };
    }

    private static QueryParameterValue scalar(Object value, StandardSQLTypeName type) {
        if (value == null) {
            return QueryParameterValue.newBuilder().setType(type).setValue(null).build();
        }
        try {
            return switch (type) {
                case STRING -> QueryParameterValue.string(value.toString());
                case INT64 -> QueryParameterValue.int64(toLong(value));
                case FLOAT64 -> QueryParameterValue.float64(toDouble(value));
                case NUMERIC -> QueryParameterValue.numeric(toDecimal(value));
                case BIGNUMERIC -> QueryParameterValue.bigNumeric(toDecimal(value));
                case BOOL -> QueryParameterValue.bool(toBoolean(value));
                case BYTES -> QueryParameterValue.bytes(toBytes(value));
                case TIMESTAMP -> QueryParameterValue.timestamp(toMicros(value));
                case DATE -> QueryParameterValue.date(toDate(value).toString());
                case DATETIME -> QueryParameterValue.dateTime(toDateTime(value).toString());
                case TIME -> QueryParameterValue.time(toTime(value).toString());
                default -> throw new BigqueryConnectorException("has the unsupported type " + type);
            };
        } catch (NumberFormatException | ArithmeticException | DateTimeParseException e) {
            throw new BigqueryConnectorException(
                    "value '" + value + "' is not a valid " + type + " (" + e.getMessage() + ")", e);
        }
    }

    private static long toLong(Object value) {
        if (value instanceof BigInteger big) {
            return big.longValueExact();
        }
        if (value instanceof Number n && !(value instanceof Double) && !(value instanceof Float)) {
            return n.longValue();
        }
        if (value instanceof Double || value instanceof Float) {
            return Decimals.parse(value.toString()).longValueExact();
        }
        return Long.parseLong(value.toString().trim());
    }

    private static double toDouble(Object value) {
        return value instanceof Number n
                ? n.doubleValue()
                : Double.parseDouble(value.toString().trim());
    }

    private static BigDecimal toDecimal(Object value) {
        BigDecimal d = value instanceof BigDecimal b
                ? Decimals.check(b)
                : Decimals.parse(value.toString().trim());
        // no exponent notation on the wire ("1E+5"); safe to expand, the range was checked
        return d.scale() < 0 ? d.setScale(0) : d;
    }

    private static boolean toBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new NumberFormatException("not true or false");
    }

    private static byte[] toBytes(Object value) {
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        try {
            return java.util.Base64.getDecoder().decode(value.toString().trim());
        } catch (IllegalArgumentException e) {
            // the value is not echoed: it may be long binary content
            throw new BigqueryConnectorException("is not valid Base64 for BYTES (" + e.getMessage() + ")", e);
        }
    }

    private static long toMicros(Object value) {
        Instant instant;
        if (value instanceof Instant i) {
            instant = i;
        } else if (value instanceof OffsetDateTime o) {
            instant = o.toInstant();
        } else if (value instanceof Date d) {
            instant = d.toInstant();
        } else {
            String text = value.toString().trim();
            instant = text.endsWith("Z")
                    ? Instant.parse(text)
                    : OffsetDateTime.parse(text).toInstant();
        }
        return Math.addExact(Math.multiplyExact(instant.getEpochSecond(), 1_000_000L), instant.getNano() / 1000);
    }

    private static LocalDate toDate(Object value) {
        return value instanceof LocalDate d
                ? d
                : LocalDate.parse(value.toString().trim());
    }

    private static LocalDateTime toDateTime(Object value) {
        return value instanceof LocalDateTime d
                ? d
                : LocalDateTime.parse(value.toString().trim());
    }

    private static LocalTime toTime(Object value) {
        return value instanceof LocalTime t
                ? t
                : LocalTime.parse(value.toString().trim());
    }
}
