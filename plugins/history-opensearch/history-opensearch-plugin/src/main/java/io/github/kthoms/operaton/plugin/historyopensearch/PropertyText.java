/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyopensearch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses the text forms of the settings that {@code bpm-platform.xml} cannot carry as objects: the engine's property
 * helper converts a property to {@code int}, {@code long}, {@code float}, {@code boolean} or leaves it a
 * {@code String}, so lists, maps and enums are accepted as text by setters with their own names. Errors name the
 * property and the line or element, never the value (it may be a secret).
 */
final class PropertyText {

    private PropertyText() {}

    /** A comma-separated list; elements are trimmed and must not be empty. A blank text is an empty list. */
    static List<String> csv(String property, String text) {
        require(property, text);
        if (text.isBlank()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        String[] parts = text.split(",", -1);
        for (int i = 0; i < parts.length; i++) {
            String element = parts[i].trim();
            if (element.isEmpty()) {
                throw new IllegalArgumentException(
                        "property '" + property + "': element " + (i + 1) + " is empty (comma-separated list)");
            }
            result.add(element);
        }
        return List.copyOf(result);
    }

    /**
     * {@code key=value} pairs, one per line (a value may contain {@code ,} and {@code ;}). Blank lines and lines
     * starting with {@code #} are ignored; a key may not repeat.
     */
    static Map<String, String> lines(String property, String text) {
        require(property, text);
        Map<String, String> result = new LinkedHashMap<>();
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals < 1 || line.substring(0, equals).isBlank()) {
                throw new IllegalArgumentException(
                        "property '" + property + "': line " + (i + 1) + " is not 'key=value'");
            }
            String key = line.substring(0, equals).strip();
            if (result.put(key, line.substring(equals + 1).strip()) != null) {
                throw new IllegalArgumentException(
                        "property '" + property + "': line " + (i + 1) + " repeats an earlier key");
            }
        }
        return Map.copyOf(result);
    }

    /** An enum constant by name, ignoring case and treating {@code -} like {@code _}. */
    static <E extends Enum<E>> E enumValue(String property, Class<E> type, String text) {
        require(property, text);
        String normalized = text.strip().toUpperCase(Locale.ROOT).replace('-', '_');
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(normalized)) {
                return constant;
            }
        }
        throw new IllegalArgumentException(
                "property '" + property + "': not one of " + Arrays.toString(type.getEnumConstants()));
    }

    private static void require(String property, String text) {
        if (text == null) {
            throw new IllegalArgumentException("property '" + property + "' needs a value");
        }
    }
}
