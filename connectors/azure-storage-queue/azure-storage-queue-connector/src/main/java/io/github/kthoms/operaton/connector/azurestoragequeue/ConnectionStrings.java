/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

/** Reads what the connection needs to know from a storage account connection string. */
final class ConnectionStrings {

    private ConnectionStrings() {}

    /** The value of a setting of the connection string, {@code null} when absent or empty. */
    static String setting(String connectionString, String name) {
        for (String part : connectionString.split(";")) {
            int equals = part.indexOf('=');
            if (equals > 0 && part.substring(0, equals).trim().equalsIgnoreCase(name)) {
                String value = part.substring(equals + 1).trim();
                return value.isEmpty() ? null : value;
            }
        }
        return null;
    }
}
