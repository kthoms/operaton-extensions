/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses the text forms of the settings that {@code bpm-platform.xml} cannot carry as objects: the engine's property
 * helper converts a property to {@code int}, {@code long}, {@code float}, {@code boolean} or leaves it a
 * {@code String}, so lists, maps and enums are accepted as text by setters with their own names. Errors name the
 * property and the line or element, never the value (it may be a secret).
 */
final class PropertyText {

    private PropertyText() {}

    /**
     * One element per line, for elements that may contain commas (a regular expression). Blank lines and lines
     * starting with {@code #} are ignored; elements are stripped.
     */
    static List<String> items(String property, String text) {
        require(property, text);
        List<String> result = new ArrayList<>();
        for (String line : text.split("\\R", -1)) {
            String item = line.strip();
            if (!item.isEmpty() && !item.startsWith("#")) {
                result.add(item);
            }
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

    private static void require(String property, String text) {
        if (text == null) {
            throw new IllegalArgumentException("property '" + property + "' needs a value");
        }
    }
}
