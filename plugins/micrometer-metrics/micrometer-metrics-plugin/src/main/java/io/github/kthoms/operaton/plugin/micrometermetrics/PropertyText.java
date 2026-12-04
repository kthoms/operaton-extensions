/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.micrometermetrics;

import java.util.ArrayList;
import java.util.List;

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

    private static void require(String property, String text) {
        if (text == null) {
            throw new IllegalArgumentException("property '" + property + "' needs a value");
        }
    }
}
