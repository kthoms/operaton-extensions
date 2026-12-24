/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads calendar sources from the text form the plugin accepts in XML configuration, where a setter takes only a
 * text: lines of the {@code java.util.Properties} format, {@code <name>.<key>=<value>} with the keys {@code url},
 * {@code auth} ({@code none}, {@code basic} or {@code bearer}), {@code username}, {@code password} and
 * {@code token}:
 *
 * <pre>
 * team.url=https://calendar.example.com/team.ics
 * team.auth=bearer
 * team.token=...
 * </pre>
 *
 * Messages name a source and a key, never a value. Stateless and thread-safe.
 */
public final class CalendarSources {

    private static final Set<String> KEYS = Set.of("url", "auth", "username", "password", "token");

    private CalendarSources() {}

    /**
     * Parses the text.
     *
     * @return the sources in name order; empty for {@code null} or blank text
     * @throws IcalOperationException for a malformed line, an unknown key or an invalid source
     */
    public static List<CalendarSource> parse(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(text));
        } catch (IOException | IllegalArgumentException e) {
            // IllegalArgumentException: a malformed \\uXXXX escape; its message can quote the text
            throw IcalOperationException.libraryFailure("The calendar sources text is not in the properties format", e);
        }
        Map<String, Map<String, String>> byName = new TreeMap<>();
        for (String key : properties.stringPropertyNames()) {
            int dot = key.lastIndexOf('.');
            String name = dot < 0 ? "" : key.substring(0, dot);
            String attribute = dot < 0 ? key : key.substring(dot + 1);
            if (name.isEmpty() || !KEYS.contains(attribute)) {
                throw new IcalOperationException(
                        "The calendar sources text has the key '%s'; expected <name>.<key> with the key one of %s"
                                .formatted(printable(key), new java.util.TreeSet<>(KEYS)));
            }
            byName.computeIfAbsent(name, n -> new LinkedHashMap<>()).put(attribute, properties.getProperty(key));
        }
        List<CalendarSource> result = new ArrayList<>(byName.size());
        for (Map.Entry<String, Map<String, String>> entry : byName.entrySet()) {
            Map<String, String> values = entry.getValue();
            if (values.containsKey("password") && values.containsKey("token")) {
                throw new IcalOperationException(
                        "The calendar source '%s' has both a password and a token".formatted(entry.getKey()));
            }
            result.add(new CalendarSource(
                    entry.getKey(),
                    values.get("url"),
                    CalendarSource.Auth.parse(values.get("auth")),
                    values.get("username"),
                    values.containsKey("password") ? values.get("password") : values.get("token")));
        }
        return result;
    }

    private static String printable(String key) {
        String text = key.chars().anyMatch(Character::isISOControl) ? "<control characters>" : key;
        return text.length() <= 80 ? text : text.substring(0, 77) + "...";
    }
}
