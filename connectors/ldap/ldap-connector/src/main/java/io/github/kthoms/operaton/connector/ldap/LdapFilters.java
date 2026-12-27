/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.sdk.Filter;
import com.unboundid.ldap.sdk.LDAPException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds LDAP search filters from a template. {@code {name}} placeholders are replaced by the named values, escaped
 * according to RFC 4515 so that a value can never add a filter term, a wildcard or close a parenthesis. The template
 * itself is taken literally.
 */
public final class LdapFilters {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_.\\-]*)}");

    private LdapFilters() {}

    /**
     * Escapes a value for use as an assertion value in a filter (RFC 4515 section 3): backslash, asterisk, both
     * parentheses and NUL become {@code \XX} hex escapes.
     */
    public static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\5c");
                case '*' -> out.append("\\2a");
                case '(' -> out.append("\\28");
                case ')' -> out.append("\\29");
                case '\u0000' -> out.append("\\00");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Replaces the placeholders of {@code template} and checks that the result is a valid filter.
     *
     * @param escape {@code true} (the default of the connector) escapes each value; {@code false} inserts values
     *     verbatim, which lets a value inject filter syntax and must only be used for trusted input
     * @throws LdapConnectorException if a placeholder has no value, a value is null, or the result is not a valid filter
     */
    public static Filter bind(String template, Map<String, Object> parameters, boolean escape) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder bound = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!parameters.containsKey(name)) {
                throw new LdapConnectorException("Filter parameter '{" + name + "}' has no value in filter '" + template
                        + "'; pass it as an input or in 'parameters'");
            }
            Object value = parameters.get(name);
            if (value == null) {
                throw new LdapConnectorException("Filter parameter '{" + name + "}' is null");
            }
            String text = value.toString();
            matcher.appendReplacement(bound, Matcher.quoteReplacement(escape ? escape(text) : text));
        }
        matcher.appendTail(bound);
        try {
            return Filter.create(bound.toString());
        } catch (LDAPException e) {
            throw new LdapConnectorException(
                    "Invalid LDAP filter: " + e.getMessage() + " (template: " + template + ")", e);
        }
    }
}
