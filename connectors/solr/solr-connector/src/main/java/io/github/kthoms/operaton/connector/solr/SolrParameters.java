/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import io.github.kthoms.operaton.connector.solr.internal.DocumentValues;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The names of the inputs and outputs of the connectors, and the conversions of their values. */
public final class SolrParameters {

    public static final String CONNECTION = "connection";
    public static final String COLLECTION = "collection";
    public static final String DOCUMENT = "document";
    public static final String DOCUMENTS = "documents";
    public static final String COMMIT = "commit";
    public static final String COMMIT_WITHIN = "commitWithin";
    public static final String ID = "id";
    public static final String UPDATE = "update";
    public static final String VERSION = "version";
    public static final String IDS = "ids";
    public static final String QUERY = "query";
    public static final String PARAMETERS = "parameters";
    public static final String FILTER_QUERIES = "filterQueries";
    public static final String FIELDS = "fields";
    public static final String SORT = "sort";
    public static final String START = "start";
    public static final String ROWS = "rows";
    public static final String FACET_FIELDS = "facetFields";
    public static final String FACET_QUERIES = "facetQueries";
    public static final String FACET_LIMIT = "facetLimit";
    public static final String FACET_MIN_COUNT = "facetMinCount";
    public static final String RESULT_FORMAT = "resultFormat";
    public static final String ALLOW_EMPTY = "allowEmpty";
    public static final String RESULT_AS = "resultAs";

    public static final String RESULT = "result";
    public static final String NUM_FOUND = "numFound";
    public static final String COUNT = "count";
    public static final String FACETS = "facets";
    public static final String FACET_QUERY_COUNTS = "facetQueryCounts";

    /** Inputs every operation reads. */
    public static final Set<String> COMMON = Set.of(CONNECTION, COLLECTION);

    /**
     * Name of a request parameter given in {@code parameters}, referenced as {@code $name} in a query: an allow-list,
     * not a block-list. Every name starts with {@code p_}, which no request parameter, local parameter or handler
     * option of Solr uses, so Solr never interprets a name as an instruction ({@code rows}, {@code shards},
     * {@code commit}, {@code rollback}, {@code NOW}, ...) however its list of parameters grows.
     */
    private static final Pattern PARAMETER_NAME = Pattern.compile("p_[A-Za-z0-9_]{1,62}");

    /** A parameter reference in a query text: {@code $name}. */
    private static final Pattern REFERENCE = Pattern.compile("\\$([A-Za-z][A-Za-z0-9_]*)");

    /** A field in {@code fields} ({@code fl}): a name, {@code *}, {@code alias:name} or a transformer like {@code [child]}. */
    private static final Pattern RETURNED_FIELD = Pattern.compile("\\[[A-Za-z]+\\]|[A-Za-z_*][A-Za-z0-9_.*:-]*");

    /** A field name in {@code facetFields}. */
    private static final Pattern FACET_FIELD = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");

    /** The whole of {@code sort}: {@code field asc|desc} items, no function queries and no local parameters. */
    private static final Pattern SORT_TEXT = Pattern.compile(
            "(?i)[A-Za-z_][A-Za-z0-9_.-]*\\s+(?:asc|desc)(?:\\s*,\\s*[A-Za-z_][A-Za-z0-9_.-]*\\s+(?:asc|desc))*");

    private SolrParameters() {}

    /** Every input name of any operation. */
    static boolean isKnownInput(String name) {
        if (COMMON.contains(name)) {
            return true;
        }
        for (SolrOperation operation : SolrOperation.values()) {
            if (operation.inputs().contains(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The request parameters of a {@code parameters} map, checked: names match the allow-list {@link #PARAMETER_NAME}
     * (so Solr never interprets one), values are text, numbers, booleans or lists of them.
     *
     * @throws SolrConnectorException naming the parameter (never its value)
     */
    public static Map<String, List<String>> requestParameters(Object value) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (value == null) {
            return result;
        }
        for (Map.Entry<String, Object> e : asMap(PARAMETERS, value).entrySet()) {
            String name = e.getKey();
            if (!PARAMETER_NAME.matcher(name).matches()) {
                throw new SolrConnectorException("Parameter name '" + SolrConnection.shorten(name, 80)
                        + "' is not allowed: a name starts with 'p_' followed by letters, digits or '_' (at most 64"
                        + " characters in all), e.g. 'p_checksum', referenced as $p_checksum");
            }
            List<String> values = new ArrayList<>();
            if (e.getValue() instanceof Collection<?> list) {
                if (list.isEmpty()) {
                    throw new SolrConnectorException("Parameter '" + name + "' is an empty list");
                }
                for (Object item : list) {
                    values.add(scalarText("parameter '" + name + "'", item));
                }
            } else {
                values.add(scalarText("parameter '" + name + "'", e.getValue()));
            }
            result.put(name, values);
        }
        return result;
    }

    /**
     * Checks that every parameter a query text references ({@code $name}, as in {@code {!term f=owner v=$p_owner}}) is
     * given in {@code parameters}: Solr reads a missing one as no value, so the query would silently match nothing.
     *
     * @throws SolrConnectorException naming the missing parameter
     */
    static void checkReferences(String what, String text, Map<String, List<String>> parameters) {
        if (text == null) {
            return;
        }
        Matcher reference = REFERENCE.matcher(text);
        while (reference.find()) {
            if (!parameters.containsKey(reference.group(1))) {
                throw new SolrConnectorException("'" + what + "' references $" + reference.group(1)
                        + " but 'parameters' has no entry '" + reference.group(1) + "'");
            }
        }
    }

    private static String scalarText(String what, Object value) {
        if (value == null) {
            throw new SolrConnectorException("The " + what + " is null; give it a value");
        }
        if (value instanceof CharSequence
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof Character
                || value instanceof UUID) {
            return value instanceof BigDecimal decimal ? decimal.toPlainString() : value.toString();
        }
        if (value instanceof Date date) {
            return date.toInstant().toString();
        }
        if (value instanceof Instant || value instanceof OffsetDateTime || value instanceof ZonedDateTime) {
            return DocumentValues.date(what, value).toInstant().toString();
        }
        throw new SolrConnectorException("The " + what + " must be text, a number, a boolean, a date or a list of"
                + " them, but is a " + value.getClass().getName());
    }

    public static Map<String, Object> asMap(String what, Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            map.forEach((k, v) -> result.put(String.valueOf(k), v));
            return result;
        }
        throw new SolrConnectorException(
                "'" + what + "' must be a map, but is a " + value.getClass().getName());
    }

    public static boolean bool(String what, Object value, boolean defaultValue) {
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
        throw new SolrConnectorException("'" + what + "' must be true or false, but is another " + typeOf(value));
    }

    /** A non-negative integer, or null if {@code value} is null. */
    public static Integer integer(String what, Object value) {
        Long n = longValue(what, value);
        if (n == null) {
            return null;
        }
        if (n < 0 || n > Integer.MAX_VALUE) {
            throw new SolrConnectorException(
                    "'" + what + "' must be between 0 and " + Integer.MAX_VALUE + ", but is " + n);
        }
        return n.intValue();
    }

    /** A whole number (may be negative), or null if {@code value} is null. */
    public static Long longValue(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            if (value instanceof Double || value instanceof Float || value instanceof BigDecimal) {
                double d = n.doubleValue();
                if (d != Math.rint(d) || Double.isInfinite(d) || Math.abs(d) >= 9.0E18) {
                    throw new SolrConnectorException("'" + what + "' must be a whole number, but is " + value);
                }
            }
            if (value instanceof BigInteger big && big.bitLength() > 63) {
                throw new SolrConnectorException("'" + what + "' is too large: " + value);
            }
            return n.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            // the value itself is not echoed: it may come from a process variable (ERR-7)
            throw new SolrConnectorException("'" + what + "' must be a whole number, but is another " + typeOf(value));
        }
    }

    /** The text of a value, or null if it is null or blank. */
    public static String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.isBlank() ? null : text;
    }

    /** A list of texts from one text or a collection; null when {@code value} is null. */
    public static List<String> texts(String what, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Collection<?> collection) {
            List<String> result = new ArrayList<>();
            for (Object item : collection) {
                if (!(item instanceof CharSequence) || item.toString().isBlank()) {
                    throw new SolrConnectorException("'" + what + "' must be a list of non-empty texts");
                }
                result.add(item.toString());
            }
            return result;
        }
        if (value instanceof CharSequence text) {
            if (text.toString().isBlank()) {
                throw new SolrConnectorException("'" + what + "' is empty");
            }
            return List.of(text.toString());
        }
        throw new SolrConnectorException("'" + what + "' must be a text or a list of texts, but is a "
                + value.getClass().getName());
    }

    /** A list of names from a comma separated text or a collection; null when {@code value} is null. */
    public static List<String> names(String what, Object value) {
        if (value == null) {
            return null;
        }
        List<String> result;
        if (value instanceof Collection<?> collection) {
            result = collection.stream().map(String::valueOf).map(String::trim).toList();
        } else if (value instanceof CharSequence text) {
            result = Arrays.stream(text.toString().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        } else {
            throw new SolrConnectorException("'" + what + "' must be a comma separated text or a list, but is a "
                    + value.getClass().getName());
        }
        if (result.isEmpty() || result.stream().anyMatch(String::isEmpty)) {
            throw new SolrConnectorException("'" + what + "' must name at least one field and no empty one");
        }
        return result;
    }

    /**
     * Checks that every item of {@code fields} is a field name (or {@code *}, an alias or a transformer such as
     * {@code [child]}): Solr parses function queries and local parameters in a field list.
     */
    static List<String> returnedFields(String what, Object value) {
        return checkItems(what, names(what, value), RETURNED_FIELD, "field names");
    }

    /** Checks that every item of {@code facetFields} is a plain field name (Solr reads local parameters there). */
    static List<String> facetFields(String what, Object value) {
        return checkItems(what, names(what, value), FACET_FIELD, "field names");
    }

    /**
     * Checks that {@code sort} is a list of {@code field asc|desc}: Solr parses function queries and local parameters
     * in a sort.
     */
    static String sort(String what, Object value) {
        String text = text(value);
        if (text != null && !SORT_TEXT.matcher(text.trim()).matches()) {
            throw new SolrConnectorException("'" + what + "' must be a comma separated list of '<field> asc|desc'"
                    + " (function queries and local parameters are not allowed)");
        }
        return text;
    }

    private static List<String> checkItems(String what, List<String> items, Pattern allowed, String kind) {
        if (items != null) {
            for (String item : items) {
                if (!allowed.matcher(item).matches()) {
                    throw new SolrConnectorException("'" + what + "' must contain only " + kind
                            + " (function queries and local parameters are not allowed)");
                }
            }
        }
        return items;
    }

    private static String typeOf(Object value) {
        return value instanceof CharSequence ? "text" : value.getClass().getName();
    }
}
