/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import com.unboundid.ldap.sdk.Attribute;
import com.unboundid.ldap.sdk.Entry;
import com.unboundid.util.StaticUtils;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Converts between directory entries and the maps the connector exchanges with the process. */
final class LdapEntries {

    static final String DN_KEY = "dn";

    /**
     * Credential attributes. They are left out of a result unless the call lists them in {@code attributes}, so a
     * search or read without {@code attributes} does not copy password hashes (or clear text passwords) into process
     * variables and history.
     */
    static final Set<String> SENSITIVE = Set.of(
            "userpassword",
            "unicodepwd",
            "authpassword",
            "sambantpassword",
            "sambalmpassword",
            "sshapassword",
            "pwdhistory",
            "ipanthash",
            "krbprincipalkey");

    private LdapEntries() {}

    /**
     * The entry as an ordered map: {@code dn} plus one key per attribute (name as returned by the server). Values are
     * lists of strings; with {@code singleValues} an attribute with exactly one value is the string itself. A value that
     * is not valid UTF-8 (a photo, a certificate) is returned Base64 encoded.
     */
    static Map<String, Object> toMap(Entry entry, boolean singleValues, List<String> requested) {
        Set<String> explicit = new HashSet<>();
        requested.forEach(name -> explicit.add(baseName(name)));
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(DN_KEY, entry.getDN());
        for (Attribute attribute : entry.getAttributes()) {
            String base = baseName(attribute.getName());
            if (SENSITIVE.contains(base) && !explicit.contains(base)) {
                continue;
            }
            List<String> values = new ArrayList<>();
            for (byte[] raw : attribute.getValueByteArrays()) {
                values.add(
                        StaticUtils.isValidUTF8(raw)
                                ? StaticUtils.toUTF8String(raw)
                                : Base64.getEncoder().encodeToString(raw));
            }
            map.put(attribute.getName(), singleValues && values.size() == 1 ? values.get(0) : values);
        }
        return map;
    }

    /** The lower-case attribute name without options ({@code userPassword;binary} is {@code userpassword}). */
    private static String baseName(String name) {
        int options = name.indexOf(';');
        return (options < 0 ? name : name.substring(0, options)).trim().toLowerCase(Locale.ROOT);
    }

    /** Attributes from a map of attribute name to a value or a collection of values. */
    static List<Attribute> toAttributes(String input, Map<String, Object> attributes) {
        if (attributes.isEmpty()) {
            throw new LdapConnectorException("Input '" + input + "' must contain at least one attribute");
        }
        List<Attribute> result = new ArrayList<>();
        attributes.forEach((name, value) -> result.add(toAttribute(input, name, value)));
        return result;
    }

    static Attribute toAttribute(String input, String name, Object value) {
        if (name == null || name.isBlank()) {
            throw new LdapConnectorException("Input '" + input + "' has an attribute with an empty name");
        }
        List<byte[]> values = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            collection.forEach(item -> values.add(toBytes(input, name, item)));
        } else {
            values.add(toBytes(input, name, value));
        }
        if (values.isEmpty()) {
            throw new LdapConnectorException(
                    "Attribute '" + name + "' in input '" + input + "' has no values; an attribute needs at least one");
        }
        return new Attribute(name, values.toArray(new byte[0][]));
    }

    /**
     * Values of a modification: a value, or a list of values. A {@code null} fails (a variable that is unexpectedly
     * null must not delete an attribute); an explicit empty list means "no values" and is what removes an attribute
     * with replace or remove.
     */
    static byte[][] toValueBytes(String input, String name, Object value) {
        if (value == null) {
            throw new LdapConnectorException("Attribute '" + name + "' in input '" + input
                    + "' has a null value; pass an explicit empty list to remove the attribute's values");
        }
        List<byte[]> values = new ArrayList<>();
        if (value instanceof Collection<?> collection) {
            collection.forEach(item -> values.add(toBytes(input, name, item)));
        } else {
            values.add(toBytes(input, name, value));
        }
        return values.toArray(new byte[0][]);
    }

    private static byte[] toBytes(String input, String name, Object value) {
        if (value == null) {
            throw new LdapConnectorException("Attribute '" + name + "' in input '" + input + "' has a null value");
        }
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        return StaticUtils.getBytes(value.toString());
    }
}
