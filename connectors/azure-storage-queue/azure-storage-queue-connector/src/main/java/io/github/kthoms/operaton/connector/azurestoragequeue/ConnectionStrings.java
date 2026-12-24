/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Reads what the connection needs to know from a storage account connection string. */
final class ConnectionStrings {

    private ConnectionStrings() {}

    /**
     * Refuses a connection string that repeats a setting (case-insensitively): the SDK and this parser could pick
     * different occurrences, so a transport check on one could be bypassed by the other.
     *
     * @throws IllegalArgumentException when a setting occurs twice; the message names no key or value
     */
    static void requireUniqueSettings(String connectionString) {
        Set<String> seen = new HashSet<>();
        for (String raw : connectionString.split(";")) {
            String part = raw.trim();
            int equals = part.indexOf('=');
            if (equals > 0 && !seen.add(part.substring(0, equals).trim().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("a setting occurs more than once");
            }
        }
    }

    /**
     * The value of a setting of the connection string, {@code null} when absent or empty. Parsed exactly as the Azure
     * SDK parses it ({@code ConnectionSettings.fromConnectionString} of azure-storage-common 12.36.2: the parts are
     * trimmed, the key is the text before the first {@code =} and is compared case-sensitively), so the transport
     * check sees the setting the SDK will use. A key in another case is a different setting for both.
     */
    static String setting(String connectionString, String name) {
        for (String raw : connectionString.split(";")) {
            String part = raw.trim();
            int equals = part.indexOf('=');
            if (equals > 0 && part.substring(0, equals).equals(name)) {
                String value = part.substring(equals + 1);
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }
}
