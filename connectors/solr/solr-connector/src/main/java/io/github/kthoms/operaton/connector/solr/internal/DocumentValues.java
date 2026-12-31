/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.internal;

import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.solr.common.SolrInputDocument;

/**
 * Turns process values into what SolrJ sends: documents for {@code solr-add} and the field operations of
 * {@code solr-atomic-update}. A value of a type Solr cannot store fails with its field name and type, never with the
 * value. Stateless.
 */
public final class DocumentValues {

    /** Deepest nesting of child documents. */
    static final int MAX_DEPTH = 32;

    /** The atomic update operations of Solr. */
    public static final Set<String> ATOMIC_OPERATIONS =
            Set.of("set", "add", "add-distinct", "remove", "removeregex", "inc");

    private DocumentValues() {}

    /**
     * A document for {@code solr-add}. Field values are text, numbers, booleans, dates (zoned), UUIDs, binary values
     * ({@code byte[]}) or lists of them; a list of maps is a list of child documents. A map as a field value is the
     * syntax of an atomic update and is refused here.
     *
     * @param what how the document is referred to in messages, e.g. {@code "documents[3]"}
     */
    public static SolrInputDocument document(String what, Object value) {
        return document(what, value, 0);
    }

    private static SolrInputDocument document(String what, Object value, int depth) {
        if (depth > MAX_DEPTH) {
            throw new SolrConnectorException(what + " nests child documents deeper than " + MAX_DEPTH + " levels");
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new SolrConnectorException(what + " must be a map of field names to values, but is "
                    + (value == null ? "null" : "a " + value.getClass().getName()));
        }
        if (map.isEmpty()) {
            throw new SolrConnectorException(what + " has no fields");
        }
        SolrInputDocument document = new SolrInputDocument();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String field = fieldName(what, e.getKey());
            String where = what + " field '" + field + "'";
            Object fieldValue = e.getValue();
            if (fieldValue instanceof Map<?, ?>) {
                throw new SolrConnectorException(where + " is a map: a map is the syntax of an atomic update (use"
                        + " solr-atomic-update); a child document is given as a list of maps");
            }
            if (isListOfMaps(fieldValue)) {
                List<SolrInputDocument> children = new ArrayList<>();
                int i = 0;
                for (Object child : (Collection<?>) fieldValue) {
                    children.add(document(where + "[" + i++ + "]", child, depth + 1));
                }
                document.addField(field, children);
            } else {
                document.addField(field, fieldValue(where, fieldValue));
            }
        }
        return document;
    }

    /**
     * The document of an atomic update: the id plus, per field, a map with one operation ({@code set}, {@code add},
     * {@code add-distinct}, {@code remove}, {@code removeregex}, {@code inc}) and its value ({@code set} to
     * {@code null} removes the field).
     */
    public static SolrInputDocument atomicUpdate(String idField, String id, Object update, Long version) {
        if (!(update instanceof Map<?, ?> map) || map.isEmpty()) {
            throw new SolrConnectorException("'update' must be a non-empty map of field names to an operation, e.g."
                    + " {\"status\": {\"set\": \"approved\"}}");
        }
        SolrInputDocument document = new SolrInputDocument();
        document.addField(idField, id);
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String field = fieldName("'update'", e.getKey());
            String where = "'update' field '" + field + "'";
            if (field.equals(idField) || field.equals("_version_")) {
                throw new SolrConnectorException(where + " cannot be updated"
                        + (field.equals(idField) ? ": it is the id field" : "; give 'version' instead"));
            }
            if (!(e.getValue() instanceof Map<?, ?> operation) || operation.size() != 1) {
                throw new SolrConnectorException(where + " must be a map with exactly one operation of "
                        + ATOMIC_OPERATIONS + ", e.g. {\"set\": value}");
            }
            Map.Entry<?, ?> op = operation.entrySet().iterator().next();
            String name = String.valueOf(op.getKey());
            if (!ATOMIC_OPERATIONS.contains(name)) {
                throw new SolrConnectorException(where + " has the unknown operation '"
                        + ResultValues.shorten(name)
                        + "'; supported: " + ATOMIC_OPERATIONS);
            }
            Object opValue = op.getValue();
            if (opValue == null && !name.equals("set")) {
                throw new SolrConnectorException(where + " operation '" + name + "' needs a value");
            }
            if (name.equals("inc") && !(opValue instanceof Number) && !(opValue instanceof CharSequence)) {
                throw new SolrConnectorException(where + " operation 'inc' needs a number");
            }
            Map<String, Object> converted = new LinkedHashMap<>();
            converted.put(name, opValue == null ? null : fieldValue(where, opValue));
            document.addField(field, converted);
        }
        if (version != null) {
            document.addField("_version_", version);
        }
        return document;
    }

    /** A value Solr can store, or a list of them for a multi-valued field. */
    static Object fieldValue(String where, Object value) {
        if (value instanceof Collection<?> list) {
            List<Object> result = new ArrayList<>(list.size());
            for (Object item : list) {
                if (item == null) {
                    throw new SolrConnectorException(
                            where + " is a list that contains null; a multi-valued field" + " holds single values");
                }
                if (item instanceof Collection<?> || item instanceof Map<?, ?>) {
                    throw new SolrConnectorException(where + " is a list that contains a "
                            + item.getClass().getName() + "; a multi-valued field holds single values");
                }
                result.add(scalar(where, item));
            }
            return result;
        }
        if (value instanceof Object[] array) {
            return fieldValue(where, Arrays.asList(array));
        }
        return scalar(where, value);
    }

    private static Object scalar(String where, Object value) {
        if (value == null
                || value instanceof String
                || value instanceof Boolean
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double
                || value instanceof byte[]) {
            return value;
        }
        if (value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        if (value instanceof BigDecimal decimal) {
            // as text: Solr parses it into the field type without a binary floating point detour
            return decimal.toPlainString();
        }
        if (value instanceof BigInteger
                || value instanceof CharSequence
                || value instanceof Character
                || value instanceof UUID) {
            return value.toString();
        }
        if (value instanceof Date || value instanceof TemporalAccessor) {
            return date(where, value);
        }
        throw new SolrConnectorException(
                where + " has a value of type " + value.getClass().getName()
                        + " that Solr cannot store; give text, a number, a boolean, a zoned date, a UUID or byte[]");
    }

    /**
     * A point in time as a {@link Date}: a {@code Date}, {@link Instant}, {@link OffsetDateTime} or
     * {@link ZonedDateTime}. A date without a zone ({@code LocalDate}, {@code LocalDateTime}) is refused: Solr stores
     * UTC and the connector does not guess the zone.
     */
    public static Date date(String where, Object value) {
        if (value instanceof Date date) {
            return date;
        }
        if (value instanceof Instant instant) {
            return Date.from(instant);
        }
        if (value instanceof OffsetDateTime odt) {
            return Date.from(odt.toInstant());
        }
        if (value instanceof ZonedDateTime zdt) {
            return Date.from(zdt.toInstant());
        }
        throw new SolrConnectorException(where + " is a " + value.getClass().getName()
                + " without a zone; give an Instant, OffsetDateTime, ZonedDateTime or java.util.Date");
    }

    private static boolean isListOfMaps(Object value) {
        if (!(value instanceof Collection<?> list) || list.isEmpty()) {
            return false;
        }
        boolean maps = list.stream().allMatch(item -> item instanceof Map<?, ?>);
        if (!maps && list.stream().anyMatch(item -> item instanceof Map<?, ?>)) {
            return false; // mixed: fieldValue refuses it with the type of the offending item
        }
        return maps;
    }

    private static String fieldName(String what, Object key) {
        String field = key == null ? "" : key.toString();
        if (field.isBlank()) {
            throw new SolrConnectorException(what + " has a field without a name");
        }
        return field;
    }
}
