/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.internal;

import io.github.kthoms.operaton.connector.neo4j.Neo4jConnectorException;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.neo4j.driver.Record;
import org.neo4j.driver.Value;
import org.neo4j.driver.types.IsoDuration;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Path;
import org.neo4j.driver.types.Point;
import org.neo4j.driver.types.Relationship;

/**
 * Converts what Neo4j returns into plain Java values a process variable can hold: nodes, relationships and paths become
 * maps, lists and maps become {@code ArrayList} and {@code LinkedHashMap}, durations text, points maps, everything else
 * stays what the driver returned (String, Long, Double, Boolean, byte[], java.time types). Nesting and the number of
 * values are bounded: a value deeper than {@code maxDepth}, or a call that converts more than {@code maxValues} values,
 * fails with {@link Neo4jConnectorException}. One instance converts one call; not thread-safe.
 *
 * <p>Graph objects:
 * <ul>
 *   <li>node: {@code elementId}, {@code labels} (list), {@code properties} (map)</li>
 *   <li>relationship: {@code elementId}, {@code type}, {@code startNodeElementId}, {@code endNodeElementId},
 *       {@code properties}</li>
 *   <li>path: {@code nodes} and {@code relationships}, lists of the maps above in path order</li>
 *   <li>point: {@code srid}, {@code x}, {@code y} and, for 3D points, {@code z}</li>
 * </ul>
 */
public final class ValueConverter {

    private final int maxDepth;
    private final int maxValues;
    private int values;

    public ValueConverter(int maxDepth, int maxValues) {
        this.maxDepth = maxDepth;
        this.maxValues = maxValues;
    }

    /** A row as a map from column name to value, in column order. */
    public Map<String, Object> row(Record record) {
        Map<String, Object> row = new LinkedHashMap<>();
        List<String> keys = record.keys();
        for (int i = 0; i < keys.size(); i++) {
            row.put(keys.get(i), value(record.get(i)));
        }
        return row;
    }

    /** One value of a record. */
    public Object value(Value value) {
        return convert(value.asObject(), 1);
    }

    private Object convert(Object o, int depth) {
        if (depth > maxDepth) {
            throw new Neo4jConnectorException("A result value is nested deeper than max-depth (" + maxDepth + ")");
        }
        if (++values > maxValues) {
            throw new Neo4jConnectorException("A call returned more than max-values (" + maxValues + ") values");
        }
        if (o == null
                || o instanceof String
                || o instanceof Number
                || o instanceof Boolean
                || o instanceof byte[]
                || o instanceof Temporal) {
            return o;
        }
        if (o instanceof Node node) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("elementId", node.elementId());
            map.put("labels", list(node.labels(), depth + 1));
            map.put("properties", properties(node.asMap(v -> v), depth + 1));
            return map;
        }
        if (o instanceof Relationship rel) {
            return relationship(rel, depth);
        }
        if (o instanceof Path path) {
            Map<String, Object> map = new LinkedHashMap<>();
            List<Object> nodes = new ArrayList<>();
            for (Node node : path.nodes()) {
                nodes.add(convert(node, depth + 2));
            }
            List<Object> rels = new ArrayList<>();
            for (Relationship rel : path.relationships()) {
                rels.add(relationship(rel, depth + 2));
            }
            map.put("nodes", nodes);
            map.put("relationships", rels);
            return map;
        }
        if (o instanceof Point point) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("srid", point.srid());
            map.put("x", point.x());
            map.put("y", point.y());
            if (!Double.isNaN(point.z())) {
                map.put("z", point.z());
            }
            return map;
        }
        if (o instanceof IsoDuration duration) {
            return duration.toString();
        }
        if (o instanceof Map<?, ?> map) {
            Map<String, Object> converted = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                converted.put(String.valueOf(e.getKey()), convert(e.getValue(), depth + 1));
            }
            return converted;
        }
        if (o instanceof Iterable<?> iterable) {
            return list(iterable, depth + 1);
        }
        throw new Neo4jConnectorException(
                "A result value of type " + o.getClass().getName() + " has no mapping to a process variable value");
    }

    private Map<String, Object> relationship(Relationship rel, int depth) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("elementId", rel.elementId());
        map.put("type", rel.type());
        map.put("startNodeElementId", rel.startNodeElementId());
        map.put("endNodeElementId", rel.endNodeElementId());
        map.put("properties", properties(rel.asMap(v -> v), depth + 1));
        return map;
    }

    private Map<String, Object> properties(Map<String, Value> properties, int depth) {
        if (depth > maxDepth) {
            throw new Neo4jConnectorException("A result value is nested deeper than max-depth (" + maxDepth + ")");
        }
        values++;
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<String, Value> e : properties.entrySet()) {
            map.put(e.getKey(), convert(e.getValue().asObject(), depth + 1));
        }
        return map;
    }

    private List<Object> list(Iterable<?> items, int depth) {
        if (depth > maxDepth) {
            throw new Neo4jConnectorException("A result value is nested deeper than max-depth (" + maxDepth + ")");
        }
        List<Object> list = new ArrayList<>();
        for (Object item : items) {
            list.add(convert(item, depth));
        }
        return list;
    }
}
