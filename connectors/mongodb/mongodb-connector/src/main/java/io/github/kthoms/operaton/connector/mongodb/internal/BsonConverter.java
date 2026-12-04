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
package io.github.kthoms.operaton.connector.mongodb.internal;

import io.github.kthoms.operaton.connector.mongodb.MongoConnectorException;
import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bson.BSONException;
import org.bson.BsonArray;
import org.bson.BsonBinary;
import org.bson.BsonBinarySubType;
import org.bson.BsonBoolean;
import org.bson.BsonDateTime;
import org.bson.BsonDecimal128;
import org.bson.BsonDocument;
import org.bson.BsonDouble;
import org.bson.BsonInt32;
import org.bson.BsonInt64;
import org.bson.BsonNull;
import org.bson.BsonObjectId;
import org.bson.BsonString;
import org.bson.BsonValue;
import org.bson.codecs.configuration.CodecConfigurationException;
import org.bson.json.JsonParseException;
import org.bson.types.Decimal128;
import org.bson.types.ObjectId;

/**
 * Conversion between process data and BSON. Stateless.
 *
 * <p><b>Input.</b> A document, filter, update or pipeline is either JSON text (MongoDB Extended JSON, so
 * {@code {"$oid": "..."}} and {@code {"$date": "..."}} work) or a {@link Map}/{@link List}/Spin JSON value from a
 * process variable. Values never become part of the JSON text: a placeholder {@code {"$param": "name"}} anywhere in
 * the structure is replaced, after parsing, by the typed value of the parameter {@code name}. A bound value cannot
 * add an operator to a query: a map with {@code $}-prefixed keys (an operator such as {@code $ne}) is rejected, and so
 * is a bound text that starts with {@code $} where MongoDB would read it as a field path or variable (an aggregation
 * expression: a pipeline, a pipeline update, below {@code $expr}); write {@code {"$literal": {"$param": "x"}}} to
 * bind such a text as a plain value. This protects values only: a Map, list or Spin value taken from a process
 * variable is the query structure itself and is trusted, except that server-side JavaScript and write stages are
 * rejected unless a connection allows them (see {@link #rejectServerSideJavaScript} and {@link #rejectWriteStages}).
 *
 * <p><b>Output.</b> {@code ObjectId} becomes its hex string, dates {@link Instant}, {@code Decimal128}
 * {@link BigDecimal}, 32/64-bit integers {@link Integer}/{@link Long}, binary subtype 4 (standard UUID, 16 bytes)
 * {@link UUID}, every other binary, including the legacy UUID subtype 3, {@code byte[]}, documents {@link LinkedHashMap}, arrays {@link ArrayList}. Use {@code {"$oid": "<hex>"}} to query by
 * an id read from a result.
 */
public final class BsonConverter {

    /** Supplies the values of {@code $param} placeholders. */
    @FunctionalInterface
    public interface Parameters {
        /** @throws MongoConnectorException if there is no parameter of this name */
        Object resolve(String name);
    }

    private static final String PARAM = "$param";
    private static final String OID = "$oid";
    private static final String LITERAL = "$literal";
    private static final String EXPR = "$expr";
    private static final String MATCH = "$match";
    private static final Set<String> SERVER_SIDE_JAVASCRIPT = Set.of("$where", "$function", "$accumulator");
    private static final Set<String> WRITE_STAGES = Set.of("$out", "$merge");

    private BsonConverter() {}

    /** A single document from {@code value} with placeholders bound. */
    public static BsonDocument document(String what, Object value, Parameters parameters) {
        return document(what, value, parameters, false);
    }

    /**
     * A single document with placeholders bound.
     *
     * @param expressionContext true if the document is an aggregation expression from the start; a filter is an
     *     expression only below {@code $expr}
     */
    public static BsonDocument document(String what, Object value, Parameters parameters, boolean expressionContext) {
        if (value == null) {
            throw new MongoConnectorException("'" + what + "' is required");
        }
        BsonValue parsed = parse(what, value, false);
        if (!parsed.isDocument()) {
            throw new MongoConnectorException("'" + what + "' must be a document, but is " + parsed.getBsonType());
        }
        return bind(parsed, parameters, expressionContext, null).asDocument();
    }

    /** A list of documents from {@code value} (JSON array text, a collection or a Spin array), placeholders bound. */
    public static List<BsonDocument> documents(String what, Object value, Parameters parameters) {
        return documents(what, value, parameters, false);
    }

    /**
     * A list of documents with placeholders bound.
     *
     * @param expressionContext true for an aggregation pipeline (aggregate, pipeline-form update): a bound text that
     *     starts with {@code $} would be read as a field path and is rejected, except below {@code $match} outside
     *     {@code $expr}, where the text is a plain comparison value
     */
    public static List<BsonDocument> documents(
            String what, Object value, Parameters parameters, boolean expressionContext) {
        if (value == null) {
            throw new MongoConnectorException("'" + what + "' is required");
        }
        BsonValue parsed = parse(what, value, true);
        if (!parsed.isArray()) {
            throw new MongoConnectorException(
                    "'" + what + "' must be an array of documents, but is " + parsed.getBsonType());
        }
        List<BsonDocument> documents = new ArrayList<>();
        for (BsonValue element :
                bind(parsed, parameters, expressionContext, null).asArray()) {
            if (!element.isDocument()) {
                throw new MongoConnectorException(
                        "'" + what + "' must contain only documents, but has a " + element.getBsonType());
            }
            documents.add(element.asDocument());
        }
        return documents;
    }

    /** True if {@code value} denotes an array (a collection, an array, or JSON text starting with '['). */
    public static boolean isArray(Object value) {
        if (value instanceof CharSequence text) {
            return text.toString().stripLeading().startsWith("[");
        }
        if (isSpin(value)) {
            return value.toString().stripLeading().startsWith("[");
        }
        return value instanceof Collection<?>
                || (value != null && value.getClass().isArray());
    }

    private static BsonValue parse(String what, Object value, boolean array) {
        try {
            if (value instanceof CharSequence || isSpin(value)) {
                String text = value.toString();
                if (array) {
                    return BsonArray.parse(text);
                }
                return BsonDocument.parse(text);
            }
            if (value instanceof BsonValue bson) {
                return bson;
            }
            if (value instanceof Map<?, ?>
                    || value instanceof Collection<?>
                    || value.getClass().isArray()) {
                return fromJava(what, value, false);
            }
        } catch (JsonParseException e) {
            // the parser's message quotes the offending token of the text (which may come from a process variable):
            // neither the message nor the cause (it would be logged with the stack trace) goes into the error
            throw new MongoConnectorException(
                    "'" + what + "' is not valid MongoDB JSON (" + e.getClass().getSimpleName() + ")");
        } catch (BSONException | IllegalArgumentException | CodecConfigurationException e) {
            throw new MongoConnectorException("'" + what + "' is not valid MongoDB JSON: " + e.getMessage(), e);
        }
        throw new MongoConnectorException("'" + what + "' must be JSON text, a map or a list, but is "
                + value.getClass().getName());
    }

    private static boolean isSpin(Object value) {
        return value != null && value.getClass().getName().startsWith("org.operaton.spin.");
    }

    /** Replaces every {@code {"$param": "name"}} by the converted parameter value. */
    private static BsonValue bind(BsonValue value, Parameters parameters, boolean expression, String parentKey) {
        if (value.isDocument()) {
            BsonDocument document = value.asDocument();
            if (document.size() == 1 && document.containsKey(PARAM)) {
                BsonValue name = document.get(PARAM);
                if (!name.isString()) {
                    throw new MongoConnectorException("A " + PARAM + " placeholder needs the parameter name as string");
                }
                String parameterName = name.asString().getValue();
                String what = "parameter '" + parameterName + "'";
                BsonValue bound = fromJava(what, parameters.resolve(parameterName), true);
                if (expression && !LITERAL.equals(parentKey)) {
                    rejectFieldPaths(what, bound);
                }
                return bound;
            }
            BsonDocument bound = new BsonDocument();
            document.forEach((k, v) -> {
                boolean next = EXPR.equals(k) || (expression && !MATCH.equals(k));
                bound.put(k, bind(v, parameters, next, k));
            });
            return bound;
        }
        if (value.isArray()) {
            BsonArray bound = new BsonArray();
            for (BsonValue element : value.asArray()) {
                bound.add(bind(element, parameters, expression, parentKey));
            }
            return bound;
        }
        return value;
    }

    /** A bound text that starts with {@code $} is a field path or variable in an aggregation expression. */
    private static void rejectFieldPaths(String what, BsonValue value) {
        if (value.isString()) {
            if (value.asString().getValue().startsWith("$")) {
                throw new MongoConnectorException("The bound value of " + what + " starts with '$' and would be read"
                        + " by MongoDB as a field path or variable in this aggregation expression. To bind it as a"
                        + " plain value write {\"$literal\": {\"$param\": \"...\"}}");
            }
        } else if (value.isDocument()) {
            value.asDocument().values().forEach(v -> rejectFieldPaths(what, v));
        } else if (value.isArray()) {
            value.asArray().forEach(v -> rejectFieldPaths(what, v));
        }
    }

    /**
     * Rejects the keys {@code $where}, {@code $function} and {@code $accumulator} anywhere in {@code value}: they run
     * JavaScript on the database server.
     *
     * @param what the input name, for the message
     * @throws MongoConnectorException if one is present; the connection property
     *     {@code allow-server-side-javascript} permits them
     */
    public static void rejectServerSideJavaScript(String what, BsonValue value) {
        rejectKeys(
                what,
                value,
                SERVER_SIDE_JAVASCRIPT,
                "runs JavaScript on the database server; set"
                        + " 'allow-server-side-javascript: true' on the connection to allow it");
    }

    /**
     * Rejects the stages {@code $out} and {@code $merge} anywhere in {@code value}: they write to collections from an
     * operation that is otherwise a read.
     *
     * @throws MongoConnectorException if one is present; the connection property {@code allow-write-stages} permits
     *     them
     */
    public static void rejectWriteStages(String what, BsonValue value) {
        rejectKeys(
                what,
                value,
                WRITE_STAGES,
                "writes to a collection; set 'allow-write-stages: true' on the" + " connection to allow it");
    }

    private static void rejectKeys(String what, BsonValue value, Set<String> forbidden, String reason) {
        if (value.isDocument()) {
            for (Map.Entry<String, BsonValue> e : value.asDocument().entrySet()) {
                if (forbidden.contains(e.getKey())) {
                    throw new MongoConnectorException("'" + what + "' uses '" + e.getKey() + "', which " + reason);
                }
                rejectKeys(what, e.getValue(), forbidden, reason);
            }
        } else if (value.isArray()) {
            value.asArray().forEach(v -> rejectKeys(what, v, forbidden, reason));
        }
    }

    /**
     * Java value to BSON.
     *
     * @param screen reject maps with {@code $}-prefixed keys (except {@code $oid}); set for bound parameter values
     */
    public static BsonValue fromJava(String what, Object value, boolean screen) {
        if (value == null) {
            return BsonNull.VALUE;
        }
        if (value instanceof BsonValue bson) {
            if (screen) {
                screenOperators(what, bson);
            }
            return bson;
        }
        if (value instanceof CharSequence text) {
            return new BsonString(text.toString());
        }
        if (value instanceof Boolean b) {
            return BsonBoolean.valueOf(b);
        }
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return new BsonInt32(((Number) value).intValue());
        }
        if (value instanceof Long l) {
            return new BsonInt64(l);
        }
        if (value instanceof Double || value instanceof Float) {
            return new BsonDouble(((Number) value).doubleValue());
        }
        if (value instanceof BigDecimal d) {
            return new BsonDecimal128(decimal(what, d));
        }
        if (value instanceof BigInteger i) {
            return i.bitLength() < 64
                    ? new BsonInt64(i.longValue())
                    : new BsonDecimal128(decimal(what, new BigDecimal(i)));
        }
        if (value instanceof Date d) {
            return new BsonDateTime(d.getTime());
        }
        if (value instanceof Instant i) {
            return new BsonDateTime(i.toEpochMilli());
        }
        if (value instanceof OffsetDateTime o) {
            return new BsonDateTime(o.toInstant().toEpochMilli());
        }
        if (value instanceof ZonedDateTime z) {
            return new BsonDateTime(z.toInstant().toEpochMilli());
        }
        if (value instanceof LocalDateTime l) {
            return new BsonDateTime(l.toInstant(ZoneOffset.UTC).toEpochMilli());
        }
        if (value instanceof LocalDate d) {
            return new BsonDateTime(d.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli());
        }
        if (value instanceof UUID u) {
            return new BsonBinary(u);
        }
        if (value instanceof ObjectId id) {
            return new BsonObjectId(id);
        }
        if (value instanceof byte[] bytes) {
            return new BsonBinary(bytes);
        }
        if (value instanceof Map<?, ?> map) {
            return fromMap(what, map, screen);
        }
        if (value instanceof Collection<?> collection) {
            BsonArray array = new BsonArray();
            for (Object element : collection) {
                array.add(fromJava(what, element, screen));
            }
            return array;
        }
        if (value.getClass().isArray()) {
            BsonArray array = new BsonArray();
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                array.add(fromJava(what, Array.get(value, i), screen));
            }
            return array;
        }
        if (isSpin(value)) {
            return parseSpin(what, value, screen);
        }
        throw new MongoConnectorException(
                "Cannot convert " + value.getClass().getName() + " in " + what + " to a BSON value");
    }

    private static BsonValue parseSpin(String what, Object spin, boolean screen) {
        String text = spin.toString();
        BsonValue parsed = text.stripLeading().startsWith("[") ? BsonArray.parse(text) : BsonDocument.parse(text);
        if (screen) {
            screenOperators(what, parsed);
        }
        return parsed;
    }

    private static BsonValue fromMap(String what, Map<?, ?> map, boolean screen) {
        if (map.size() == 1 && map.containsKey(OID)) {
            Object hex = map.get(OID);
            if (!(hex instanceof CharSequence) || !ObjectId.isValid(hex.toString())) {
                throw new MongoConnectorException("'" + OID + "' in " + what + " must be a 24 character hex string");
            }
            return new BsonObjectId(new ObjectId(hex.toString()));
        }
        BsonDocument document = new BsonDocument();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String key = String.valueOf(e.getKey());
            if (screen && key.startsWith("$")) {
                throw new MongoConnectorException("A bound value in " + what + " has the key '" + key
                        + "': keys starting with '$' are MongoDB operators and are not accepted in bound values");
            }
            document.put(key, fromJava(what, e.getValue(), screen));
        }
        return document;
    }

    private static void screenOperators(String what, BsonValue value) {
        if (value.isDocument()) {
            value.asDocument().forEach((k, v) -> {
                if (k.startsWith("$")) {
                    throw new MongoConnectorException("A bound value in " + what + " has the key '" + k
                            + "': keys starting with '$' are MongoDB operators and are not accepted in bound values");
                }
                screenOperators(what, v);
            });
        } else if (value.isArray()) {
            value.asArray().forEach(v -> screenOperators(what, v));
        }
    }

    private static Decimal128 decimal(String what, BigDecimal value) {
        try {
            return new Decimal128(value);
        } catch (NumberFormatException e) {
            throw new MongoConnectorException("The decimal " + value + " in " + what + " does not fit a Decimal128", e);
        }
    }

    /** BSON to Java, see the class description. */
    public static Object toJava(BsonValue value) {
        switch (value.getBsonType()) {
            case DOCUMENT:
                return toJava(value.asDocument());
            case ARRAY:
                List<Object> list = new ArrayList<>(value.asArray().size());
                for (BsonValue element : value.asArray()) {
                    list.add(toJava(element));
                }
                return list;
            case STRING:
                return value.asString().getValue();
            case INT32:
                return value.asInt32().getValue();
            case INT64:
                return value.asInt64().getValue();
            case DOUBLE:
                return value.asDouble().getValue();
            case BOOLEAN:
                return value.asBoolean().getValue();
            case NULL:
                return null;
            case OBJECT_ID:
                return value.asObjectId().getValue().toHexString();
            case DATE_TIME:
                return Instant.ofEpochMilli(value.asDateTime().getValue());
            case DECIMAL128:
                Decimal128 decimal = value.asDecimal128().getValue();
                if (decimal.isNaN() || decimal.isInfinite()) {
                    throw new MongoConnectorException(
                            "A Decimal128 value is " + decimal + ", which BigDecimal cannot hold");
                }
                return decimal.bigDecimalValue();
            case BINARY:
                var binary = value.asBinary();
                byte type = binary.getType();
                if ((type == BsonBinarySubType.UUID_STANDARD.getValue()) && binary.getData().length == 16) {
                    return binary.asUuid();
                }
                return binary.getData();
            case TIMESTAMP:
                return value.asTimestamp().getValue();
            case REGULAR_EXPRESSION:
                var regex = value.asRegularExpression();
                return "/" + regex.getPattern() + "/" + regex.getOptions();
            case SYMBOL:
                return value.asSymbol().getSymbol();
            case JAVASCRIPT:
                return value.asJavaScript().getCode();
            default:
                throw new MongoConnectorException(
                        "A value of BSON type " + value.getBsonType() + " cannot be mapped to a process variable");
        }
    }

    public static Map<String, Object> toJava(BsonDocument document) {
        Map<String, Object> map = new LinkedHashMap<>();
        document.forEach((k, v) -> map.put(k, toJava(v)));
        return map;
    }
}
