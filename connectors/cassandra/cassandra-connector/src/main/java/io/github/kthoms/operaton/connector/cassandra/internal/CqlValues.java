/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra.internal;

import com.datastax.oss.driver.api.core.cql.ColumnDefinition;
import com.datastax.oss.driver.api.core.cql.Row;
import com.datastax.oss.driver.api.core.data.CqlDuration;
import com.datastax.oss.driver.api.core.data.TupleValue;
import com.datastax.oss.driver.api.core.data.UdtValue;
import com.datastax.oss.driver.api.core.type.DataType;
import com.datastax.oss.driver.api.core.type.DataTypes;
import com.datastax.oss.driver.api.core.type.ListType;
import com.datastax.oss.driver.api.core.type.MapType;
import com.datastax.oss.driver.api.core.type.SetType;
import com.datastax.oss.driver.api.core.type.TupleType;
import com.datastax.oss.driver.api.core.type.UserDefinedType;
import com.datastax.oss.driver.api.core.type.codec.TypeCodec;
import com.datastax.oss.driver.api.core.type.codec.registry.CodecRegistry;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Converts between the values of process variables and CQL values, by the CQL type the statement declares for the
 * variable. Input conversion is exact: a number that does not fit the column type, a text that is no UUID and a value of
 * the wrong kind fail with a message that names the variable; nothing is rounded, truncated or guessed. Stateless.
 *
 * <p>Output values are plain serializable Java types: text as {@code String}, {@code int} as {@code Integer},
 * {@code bigint} and {@code counter} as {@code Long}, {@code varint} as {@code BigInteger}, {@code decimal} as
 * {@code BigDecimal}, {@code timestamp} as {@code Instant}, {@code date} as {@code LocalDate}, {@code time} as
 * {@code LocalTime}, {@code blob} as {@code byte[]}, {@code inet} as its textual address, {@code duration} as its CQL
 * text, collections as {@code ArrayList}, {@code LinkedHashSet} and {@code LinkedHashMap}, user defined types as
 * {@code LinkedHashMap} and tuples as {@code ArrayList}.
 */
public final class CqlValues {

    private CqlValues() {}

    /**
     * Converts {@code value} to the Java type the codec of CQL type {@code type} expects.
     *
     * @param what names the variable in a failure message
     */
    public static Object toCql(DataType type, Object value, String what, CodecRegistry codecs) {
        if (value == null) {
            return null;
        }
        if (type.equals(DataTypes.ASCII) || type.equals(DataTypes.TEXT)) {
            if (value instanceof CharSequence text) {
                return text.toString();
            }
            throw mismatch(what, type, value);
        }
        if (type.equals(DataTypes.BOOLEAN)) {
            return bool(type, value, what);
        }
        if (type.equals(DataTypes.TINYINT)) {
            return (byte) integral(type, value, what, Byte.MIN_VALUE, Byte.MAX_VALUE);
        }
        if (type.equals(DataTypes.SMALLINT)) {
            return (short) integral(type, value, what, Short.MIN_VALUE, Short.MAX_VALUE);
        }
        if (type.equals(DataTypes.INT)) {
            return (int) integral(type, value, what, Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        if (type.equals(DataTypes.BIGINT) || type.equals(DataTypes.COUNTER)) {
            return integral(type, value, what, Long.MIN_VALUE, Long.MAX_VALUE);
        }
        if (type.equals(DataTypes.VARINT)) {
            return bigInteger(type, value, what, MAX_VARINT_DIGITS, "at most " + MAX_VARINT_DIGITS + " digits");
        }
        if (type.equals(DataTypes.FLOAT)) {
            return floating(type, value, what, true);
        }
        if (type.equals(DataTypes.DOUBLE)) {
            return floating(type, value, what, false);
        }
        if (type.equals(DataTypes.DECIMAL)) {
            return bigDecimal(type, value, what);
        }
        if (type.equals(DataTypes.UUID) || type.equals(DataTypes.TIMEUUID)) {
            return uuid(type, value, what);
        }
        if (type.equals(DataTypes.TIMESTAMP)) {
            return timestamp(type, value, what);
        }
        if (type.equals(DataTypes.DATE)) {
            return date(type, value, what);
        }
        if (type.equals(DataTypes.TIME)) {
            return time(type, value, what);
        }
        if (type.equals(DataTypes.BLOB)) {
            if (value instanceof byte[] bytes) {
                return ByteBuffer.wrap(bytes.clone());
            }
            if (value instanceof ByteBuffer buffer) {
                return buffer.duplicate();
            }
            throw mismatch(what, type, value);
        }
        if (type.equals(DataTypes.INET)) {
            return inet(type, value, what);
        }
        if (type.equals(DataTypes.DURATION)) {
            if (value instanceof CqlDuration duration) {
                return duration;
            }
            if (value instanceof CharSequence text) {
                try {
                    return CqlDuration.from(text.toString());
                } catch (IllegalArgumentException e) {
                    throw new CassandraConnectorException("'" + what + "' is not a CQL duration");
                }
            }
            throw mismatch(what, type, value);
        }
        if (type instanceof ListType list) {
            List<Object> result = new ArrayList<>();
            int i = 0;
            for (Object element : elements(type, value, what)) {
                result.add(toCql(
                        list.getElementType(), notNull(element, what + "[" + i + "]"), what + "[" + i + "]", codecs));
                i++;
            }
            return result;
        }
        if (type instanceof SetType set) {
            Set<Object> result = new LinkedHashSet<>();
            int i = 0;
            for (Object element : elements(type, value, what)) {
                result.add(toCql(
                        set.getElementType(), notNull(element, what + "[" + i + "]"), what + "[" + i + "]", codecs));
                i++;
            }
            return result;
        }
        if (type instanceof MapType map) {
            if (!(value instanceof Map<?, ?> source)) {
                throw mismatch(what, type, value);
            }
            Map<Object, Object> result = new LinkedHashMap<>();
            int i = 0;
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                // the position, never the key: a key is data and messages end up in the process history
                String key = what + "{entry " + i++ + "}";
                result.put(
                        toCql(map.getKeyType(), notNull(entry.getKey(), key + " key"), key, codecs),
                        toCql(map.getValueType(), notNull(entry.getValue(), key + " value"), key, codecs));
            }
            return result;
        }
        if (type instanceof UserDefinedType udt) {
            if (value instanceof UdtValue ready) {
                return ready;
            }
            if (!(value instanceof Map<?, ?> source)) {
                throw mismatch(what, type, value);
            }
            UdtValue result = udt.newValue();
            for (Map.Entry<?, ?> entry : source.entrySet()) {
                int index = fieldIndex(udt, String.valueOf(entry.getKey()), what);
                DataType fieldType = udt.getFieldTypes().get(index);
                result = result.set(
                        index,
                        toCql(
                                fieldType,
                                entry.getValue(),
                                what + "." + udt.getFieldNames().get(index).asInternal(),
                                codecs),
                        codecs.<Object>codecFor(fieldType));
            }
            return result;
        }
        if (type instanceof TupleType tuple) {
            if (value instanceof TupleValue ready) {
                return ready;
            }
            List<Object> source = new ArrayList<>(elements(type, value, what));
            if (source.size() != tuple.getComponentTypes().size()) {
                throw new CassandraConnectorException(
                        "'" + what + "' must have " + tuple.getComponentTypes().size() + " elements for the CQL type "
                                + type.asCql(false, false) + ", but has " + source.size());
            }
            TupleValue result = tuple.newValue();
            for (int i = 0; i < source.size(); i++) {
                DataType componentType = tuple.getComponentTypes().get(i);
                result = result.set(
                        i,
                        toCql(componentType, source.get(i), what + "[" + i + "]", codecs),
                        codecs.<Object>codecFor(componentType));
            }
            return result;
        }
        throw new CassandraConnectorException(
                "'" + what + "' has the CQL type " + type.asCql(false, false) + ", which the connector cannot bind");
    }

    /**
     * {@code element} of a list, set or map; a null fails, because the driver's collection codecs cannot encode it (a
     * component of a tuple or a user defined type may be null and is not checked here).
     */
    private static Object notNull(Object element, String what) {
        if (element == null) {
            throw new CassandraConnectorException("'" + what + "' is null; CQL collections cannot hold null");
        }
        return element;
    }

    /** The codec for binding a value of CQL type {@code type}. */
    public static TypeCodec<Object> codec(CodecRegistry codecs, DataType type) {
        return codecs.codecFor(type);
    }

    /** A row as a map from column name (as the statement names it) to converted value. */
    public static Map<String, Object> row(Row row) {
        Map<String, Object> result = new LinkedHashMap<>();
        int i = 0;
        for (ColumnDefinition column : row.getColumnDefinitions()) {
            result.put(column.getName().asInternal(), fromCql(row.getObject(i)));
            i++;
        }
        return result;
    }

    /**
     * The size in bytes of the values of a row as the server sent them (the serialized form of every column; a null
     * column counts 0). Callers sum it over a result to bound what one call loads into memory and into process variables.
     */
    public static long serializedSize(Row row) {
        long size = 0;
        for (int i = 0; i < row.getColumnDefinitions().size(); i++) {
            ByteBuffer raw = row.getBytesUnsafe(i);
            if (raw != null) {
                size += raw.remaining();
            }
        }
        return size;
    }

    /** Converts a value read from the driver to a serializable Java value, see the class description. */
    public static Object fromCql(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof ByteBuffer buffer) {
            ByteBuffer copy = buffer.duplicate();
            byte[] bytes = new byte[copy.remaining()];
            copy.get(bytes);
            return bytes;
        }
        if (value instanceof UdtValue udt) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (int i = 0; i < udt.size(); i++) {
                result.put(udt.getType().getFieldNames().get(i).asInternal(), fromCql(udt.getObject(i)));
            }
            return result;
        }
        if (value instanceof TupleValue tuple) {
            List<Object> result = new ArrayList<>();
            for (int i = 0; i < tuple.size(); i++) {
                result.add(fromCql(tuple.getObject(i)));
            }
            return result;
        }
        if (value instanceof InetAddress address) {
            return address.getHostAddress();
        }
        if (value instanceof CqlDuration duration) {
            return duration.toString();
        }
        if (value instanceof List<?> list) {
            List<Object> result = new ArrayList<>();
            list.forEach(e -> result.add(fromCql(e)));
            return result;
        }
        if (value instanceof Set<?> set) {
            Set<Object> result = new LinkedHashSet<>();
            set.forEach(e -> result.add(fromCql(e)));
            return result;
        }
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(fromCql(k), fromCql(v)));
            return result;
        }
        return value;
    }

    private static Collection<?> elements(DataType type, Object value, String what) {
        if (value instanceof Collection<?> collection) {
            return collection;
        }
        if (value instanceof Object[] array) {
            // Arrays.asList: an element may be null (List.of refuses it)
            return Arrays.asList(array);
        }
        throw mismatch(what, type, value);
    }

    private static int fieldIndex(UserDefinedType udt, String field, String what) {
        for (int i = 0; i < udt.getFieldNames().size(); i++) {
            if (udt.getFieldNames().get(i).asInternal().equalsIgnoreCase(field)) {
                return i;
            }
        }
        throw new CassandraConnectorException("'" + what + "' has a field that the CQL type " + udt.asCql(false, false)
                + " does not have; fields: " + udt.getFieldNames());
    }

    private static Boolean bool(DataType type, Object value, String what) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof CharSequence text) {
            if (text.toString().equalsIgnoreCase("true")) {
                return true;
            }
            if (text.toString().equalsIgnoreCase("false")) {
                return false;
            }
        }
        throw mismatch(what, type, value);
    }

    /**
     * A {@code float} or {@code double}. The conversion must not change the number: the result, written in its shortest
     * decimal form, has to equal the value that was given (so {@code 0.1} is accepted and {@code 16777217} for a
     * {@code float} is not), and a number too large or too small for the type fails instead of becoming infinity or
     * zero. A {@code Float} or {@code Double} that is itself NaN or infinite is passed on as it is.
     */
    private static Object floating(DataType type, Object value, String what, boolean single) {
        if ((value instanceof Float || value instanceof Double) && !Double.isFinite(((Number) value).doubleValue())) {
            double special = ((Number) value).doubleValue();
            return single ? (Object) (float) special : (Object) special;
        }
        BigDecimal exact = bigDecimal(type, value, what);
        double result = single ? exact.floatValue() : exact.doubleValue();
        BigDecimal back = Double.isFinite(result) ? shortestDecimal(result, single) : null;
        if (back == null || back.compareTo(exact) != 0) {
            throw new CassandraConnectorException("'" + what + "' cannot be stored as the CQL type "
                    + type.asCql(false, false) + " without changing it (out of range or more precision than the type"
                    + " holds); use decimal for exact numbers");
        }
        return single ? (Object) (float) result : (Object) result;
    }

    /**
     * The decimal with the fewest significant digits that converts back to {@code value}, found by rounding the exact
     * binary value to growing precision (independent of the JDK's {@code toString}, whose shortest form is only
     * guaranteed from JDK 19).
     */
    private static BigDecimal shortestDecimal(double value, boolean single) {
        BigDecimal exactBinary = new BigDecimal(value);
        int max = single ? 9 : 17;
        for (int digits = 1; digits <= max; digits++) {
            BigDecimal candidate = exactBinary.round(new MathContext(digits, RoundingMode.HALF_EVEN));
            boolean same = single ? candidate.floatValue() == (float) value : candidate.doubleValue() == value;
            if (same) {
                return candidate;
            }
        }
        return exactBinary;
    }

    /**
     * Most decimal digits of a {@code varint} value. CQL itself has no limit; this one keeps a value such as
     * {@code 1E+999999999} from being expanded into a billion-digit integer in memory.
     */
    public static final int MAX_VARINT_DIGITS = 1000;

    private static long integral(DataType type, Object value, String what, long min, long max) {
        String range = min + " to " + max;
        BigInteger integer = bigInteger(type, value, what, String.valueOf(max).length(), range);
        if (integer.compareTo(BigInteger.valueOf(min)) < 0 || integer.compareTo(BigInteger.valueOf(max)) > 0) {
            throw outOfRange(type, what, range);
        }
        return integer.longValueExact();
    }

    /**
     * The whole number {@code value} is. The number of its digits is checked on the decimal form (precision minus
     * scale, after stripping trailing zeros), before it is expanded into a {@link BigInteger}: an exponent such as
     * {@code 1E+999999999} fails at once instead of building a huge integer, and {@code 1E-999999999} is no whole number.
     *
     * @param maxDigits most digits the type takes; more fail as out of range
     * @param range the type's range, for the message
     */
    private static BigInteger bigInteger(DataType type, Object value, String what, int maxDigits, String range) {
        BigDecimal decimal =
                value instanceof BigInteger integer ? new BigDecimal(integer) : bigDecimal(type, value, what);
        if (decimal.signum() == 0) {
            return BigInteger.ZERO;
        }
        BigDecimal stripped = decimal.stripTrailingZeros();
        if (stripped.scale() > 0) {
            throw new CassandraConnectorException(
                    "'" + what + "' is not a whole number, for the CQL type " + type.asCql(false, false));
        }
        // scale <= 0: the integer digits are the precision plus the trailing zeros the negative scale stands for
        long digits = (long) stripped.precision() - stripped.scale();
        if (digits > maxDigits) {
            throw outOfRange(type, what, range);
        }
        return stripped.toBigIntegerExact();
    }

    private static CassandraConnectorException outOfRange(DataType type, String what, String range) {
        return new CassandraConnectorException(
                "'" + what + "' is outside the range of the CQL type " + type.asCql(false, false) + " (" + range + ")");
    }

    private static BigDecimal bigDecimal(DataType type, Object value, String what) {
        if (value instanceof BigDecimal decimal) {
            return decimal;
        }
        if (value instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return BigDecimal.valueOf(((Number) value).longValue());
        }
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw mismatch(what, type, value);
            }
            return new BigDecimal(value.toString());
        }
        if (value instanceof CharSequence text) {
            try {
                return new BigDecimal(text.toString().trim());
            } catch (NumberFormatException e) {
                throw new CassandraConnectorException(
                        "'" + what + "' is not a number for the CQL type " + type.asCql(false, false));
            }
        }
        throw mismatch(what, type, value);
    }

    private static UUID uuid(DataType type, Object value, String what) {
        if (value instanceof UUID uuid) {
            return uuid;
        }
        if (value instanceof CharSequence text) {
            try {
                return UUID.fromString(text.toString().trim());
            } catch (IllegalArgumentException e) {
                throw new CassandraConnectorException("'" + what + "' is not a UUID");
            }
        }
        throw mismatch(what, type, value);
    }

    private static Instant timestamp(DataType type, Object value, String what) {
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Date date) {
            return date.toInstant();
        }
        if (value instanceof ZonedDateTime zoned) {
            return zoned.toInstant();
        }
        if (value instanceof OffsetDateTime offset) {
            return offset.toInstant();
        }
        if (value instanceof CharSequence text) {
            try {
                return Instant.parse(text.toString().trim());
            } catch (DateTimeParseException e) {
                throw new CassandraConnectorException(
                        "'" + what + "' is not an ISO-8601 instant with a zone, for example 2026-12-24T10:15:30Z");
            }
        }
        throw mismatch(what, type, value);
    }

    private static LocalDate date(DataType type, Object value, String what) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof CharSequence text) {
            try {
                return LocalDate.parse(text.toString().trim());
            } catch (DateTimeParseException e) {
                throw new CassandraConnectorException("'" + what + "' is not an ISO-8601 date");
            }
        }
        throw mismatch(what, type, value);
    }

    private static LocalTime time(DataType type, Object value, String what) {
        if (value instanceof LocalTime time) {
            return time;
        }
        if (value instanceof CharSequence text) {
            try {
                return LocalTime.parse(text.toString().trim());
            } catch (DateTimeParseException e) {
                throw new CassandraConnectorException("'" + what + "' is not an ISO-8601 time");
            }
        }
        throw mismatch(what, type, value);
    }

    private static InetAddress inet(DataType type, Object value, String what) {
        if (value instanceof InetAddress address) {
            return address;
        }
        if (value instanceof CharSequence text) {
            String literal = text.toString().trim();
            // only IP literals: a host name would make this a DNS lookup
            if (!literal.matches("[0-9.]+") && !literal.contains(":")) {
                throw new CassandraConnectorException("'" + what + "' must be an IP address, not a host name");
            }
            try {
                return InetAddress.getByName(literal);
            } catch (UnknownHostException e) {
                throw new CassandraConnectorException("'" + what + "' is not an IP address");
            }
        }
        throw mismatch(what, type, value);
    }

    private static CassandraConnectorException mismatch(String what, DataType type, Object value) {
        return new CassandraConnectorException("'" + what + "' is a "
                + value.getClass().getName() + ", which cannot be bound to the CQL type " + type.asCql(false, false));
    }
}
