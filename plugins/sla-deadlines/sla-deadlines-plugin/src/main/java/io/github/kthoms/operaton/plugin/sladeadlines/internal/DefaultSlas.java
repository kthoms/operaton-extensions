/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.internal;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaDeadlinesException;
import java.util.LinkedHashMap;
import java.util.Map;

/** The default process SLAs by process definition key. */
public final class DefaultSlas {

    private DefaultSlas() {}

    /**
     * Parses lines of {@code processDefinitionKey=PT4H}; blank lines and lines starting with {@code #} are skipped.
     *
     * @throws SlaDeadlinesException on a line without {@code =}, an empty key, a duplicate key or an invalid duration
     */
    public static Map<String, String> parseLines(String lines) {
        Map<String, String> result = new LinkedHashMap<>();
        if (lines == null) {
            return result;
        }
        int number = 0;
        for (String line : lines.split("\\R")) {
            number++;
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("#")) {
                continue;
            }
            int equals = stripped.indexOf('=');
            if (equals < 1) {
                throw new SlaDeadlinesException("defaultSlasLines line " + number
                        + ": expected '<processDefinitionKey>=<duration>' but got '" + stripped + "'");
            }
            add(
                    result,
                    stripped.substring(0, equals),
                    stripped.substring(equals + 1),
                    "defaultSlasLines line " + number);
        }
        return result;
    }

    /**
     * Adds one default SLA.
     *
     * @throws SlaDeadlinesException on an empty key, a duplicate key or an invalid duration
     */
    public static void add(Map<String, String> into, String key, String duration, String where) {
        String strippedKey = key == null ? "" : key.strip();
        if (strippedKey.isEmpty()) {
            throw new SlaDeadlinesException(where + ": the process definition key is empty");
        }
        String text = DurationText.require(duration, where + " (process '" + strippedKey + "')");
        if (into.putIfAbsent(strippedKey, text) != null) {
            throw new SlaDeadlinesException(
                    where + ": process definition key '" + strippedKey + "' has two default SLAs");
        }
    }
}
