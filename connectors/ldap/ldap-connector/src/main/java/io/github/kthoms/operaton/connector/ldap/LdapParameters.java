/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Names of the connector inputs and typed access to them. Inputs come from BPMN as strings, numbers, lists and maps;
 * every getter fails with a message naming the input when the value has the wrong type.
 */
public final class LdapParameters {

    public static final String CONNECTION = "connection";
    public static final String BASE = "base";
    public static final String FILTER = "filter";
    public static final String PARAMETERS = "parameters";
    public static final String ESCAPE_FILTER_VALUES = "escapeFilterValues";
    public static final String SCOPE = "scope";
    public static final String ATTRIBUTES = "attributes";
    public static final String SINGLE_VALUES = "singleValues";
    public static final String SIZE_LIMIT = "sizeLimit";
    public static final String TIME_LIMIT = "timeLimit";
    public static final String TRUNCATE = "truncate";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String EMPTY_RESULT_ERROR_CODE = "emptyResultErrorCode";
    public static final String DN = "dn";
    public static final String ALLOW_MISSING = "allowMissing";
    public static final String NOT_FOUND_ERROR_CODE = "notFoundErrorCode";
    public static final String ALREADY_EXISTS_ERROR_CODE = "alreadyExistsErrorCode";
    public static final String MODIFICATIONS = "modifications";
    public static final String ADD = "add";
    public static final String REPLACE = "replace";
    public static final String REMOVE = "remove";
    public static final String RECURSIVE = "recursive";
    public static final String PASSWORD = "password";
    public static final String PASSWORD_VARIABLE = "passwordVariable";
    public static final String SECRET_ATTRIBUTES = "secretAttributes";
    public static final String REPLACE_SECRETS = "replaceSecrets";

    /** Inputs that are never taken as a named filter parameter. */
    public static final Set<String> RESERVED = Set.of(
            CONNECTION,
            BASE,
            FILTER,
            PARAMETERS,
            ESCAPE_FILTER_VALUES,
            SCOPE,
            ATTRIBUTES,
            SINGLE_VALUES,
            SIZE_LIMIT,
            TIME_LIMIT,
            TRUNCATE,
            RESULT_FORMAT,
            ALLOW_EMPTY,
            EMPTY_RESULT_ERROR_CODE,
            DN,
            ALLOW_MISSING,
            NOT_FOUND_ERROR_CODE,
            ALREADY_EXISTS_ERROR_CODE,
            MODIFICATIONS,
            ADD,
            REPLACE,
            REMOVE,
            RECURSIVE,
            PASSWORD,
            PASSWORD_VARIABLE,
            SECRET_ATTRIBUTES,
            REPLACE_SECRETS);

    private final Map<String, Object> values;

    public LdapParameters(Map<String, Object> values) {
        this.values = values;
    }

    public Object get(String name) {
        return values.get(name);
    }

    public boolean has(String name) {
        return values.get(name) != null;
    }

    /** The text of an input, trimmed to {@code null} when absent or blank. */
    public String text(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    public String requiredText(String name) {
        String text = text(name);
        if (text == null) {
            throw new LdapConnectorException("Input '" + name + "' is required");
        }
        return text;
    }

    public boolean bool(String name, boolean defaultValue) {
        Object value = values.get(name);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new LdapConnectorException("Input '" + name + "' must be true or false, but is '" + value + "'");
    }

    /** A non-negative integer input, or {@code null} when absent. */
    public Integer nonNegativeInt(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        int number;
        if (value instanceof Number n && n.doubleValue() == n.intValue()) {
            number = n.intValue();
        } else {
            try {
                number = Integer.parseInt(value.toString().trim());
            } catch (NumberFormatException e) {
                throw new LdapConnectorException("Input '" + name + "' must be an integer, but is '" + value + "'", e);
            }
        }
        if (number < 0) {
            throw new LdapConnectorException("Input '" + name + "' must not be negative, but is " + number);
        }
        return number;
    }

    /** A list of strings: a collection, an array, or a comma-separated text. Empty when absent. */
    public List<String> stringList(String name) {
        return stringList(name, values.get(name));
    }

    static List<String> stringList(String name, Object value) {
        if (value == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item == null) {
                    throw new LdapConnectorException("Input '" + name + "' contains a null element");
                }
                result.add(item.toString());
            }
        } else if (value instanceof Object[] array) {
            for (Object item : array) {
                if (item == null) {
                    throw new LdapConnectorException("Input '" + name + "' contains a null element");
                }
                result.add(item.toString());
            }
        } else {
            for (String part : value.toString().split(",")) {
                if (!part.isBlank()) {
                    result.add(part.trim());
                }
            }
        }
        return result;
    }

    /** A map input, or an empty map when absent. */
    public Map<String, Object> map(String name) {
        return asMap(name, values.get(name));
    }

    static Map<String, Object> asMap(String name, Object value) {
        if (value == null) {
            return Collections.emptyMap();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new LdapConnectorException("Input '" + name + "' must be a map, but is "
                    + value.getClass().getName());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k), v));
        return result;
    }

    /** A list of maps input, or an empty list when absent. */
    public List<Map<String, Object>> mapList(String name) {
        Object value = values.get(name);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof Collection<?> collection)) {
            throw new LdapConnectorException("Input '" + name + "' must be a list of maps, but is "
                    + value.getClass().getName());
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : collection) {
            result.add(asMap(name + " element", item));
        }
        return result;
    }

    /** The values that fill a named filter parameter: the {@code parameters} map plus every non-reserved input. */
    public Map<String, Object> filterParameters() {
        Map<String, Object> result = new LinkedHashMap<>();
        values.forEach((k, v) -> {
            if (!RESERVED.contains(k)) {
                result.put(k, v);
            }
        });
        result.putAll(map(PARAMETERS));
        return result;
    }
}
