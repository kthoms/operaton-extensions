/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.internal;

import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.solr.common.EnumFieldValue;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;

/**
 * Turns the field values of Solr's answer into plain Java values a process variable can hold: text, numbers, booleans,
 * dates as ISO-8601 text in UTC ({@code 2026-12-31T10:15:30Z}), binary values as Base64 text, multi-valued fields as
 * lists and child documents as maps. A value of another type fails with its field name and type. Stateless.
 */
public final class ResultValues {

    /** Deepest nesting of child documents read. */
    static final int MAX_DEPTH = 32;

    private ResultValues() {}

    /** The documents of an answer, each as a map of its fields in the order Solr returned them. */
    public static List<Map<String, Object>> documents(SolrDocumentList documents) {
        List<Map<String, Object>> result = new ArrayList<>(documents.size());
        for (SolrDocument document : documents) {
            result.add(document(document, "result[" + result.size() + "]", 0));
        }
        return result;
    }

    private static Map<String, Object> document(SolrDocument document, String where, int depth) {
        if (depth > MAX_DEPTH) {
            throw new SolrConnectorException(where + " nests child documents deeper than " + MAX_DEPTH + " levels");
        }
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, Object> field : document) {
            map.put(field.getKey(), value(field.getValue(), where + "." + field.getKey(), depth));
        }
        if (document.hasChildDocuments()) {
            List<Object> children = new ArrayList<>();
            for (SolrDocument child : document.getChildDocuments()) {
                children.add(document(child, where + "._childDocuments_[" + children.size() + "]", depth + 1));
            }
            map.put("_childDocuments_", children);
        }
        return map;
    }

    private static Object value(Object value, String where, int depth) {
        if (value == null
                || value instanceof String
                || value instanceof Boolean
                || value instanceof Integer
                || value instanceof Long
                || value instanceof Float
                || value instanceof Double
                || value instanceof BigDecimal
                || value instanceof BigInteger) {
            return value;
        }
        if (value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof UUID || value instanceof CharSequence) {
            return value.toString();
        }
        if (value instanceof EnumFieldValue enumValue) {
            return enumValue.toString();
        }
        if (value instanceof byte[] bytes) {
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof ByteBuffer buffer) {
            ByteBuffer copy = buffer.duplicate();
            byte[] bytes = new byte[copy.remaining()];
            copy.get(bytes);
            return Base64.getEncoder().encodeToString(bytes);
        }
        if (value instanceof SolrDocument child) {
            return document(child, where, depth + 1);
        }
        if (value instanceof Collection<?> list) {
            List<Object> result = new ArrayList<>(list.size());
            for (Object item : list) {
                result.add(value(item, where + "[" + result.size() + "]", depth));
            }
            return result;
        }
        throw new SolrConnectorException(where + " has a value of type "
                + value.getClass().getName() + " that the connector cannot convert; leave the field out with 'fields'");
    }

    static String shorten(String text) {
        return text.length() > 40 ? text.substring(0, 40) + "..." : text;
    }
}
