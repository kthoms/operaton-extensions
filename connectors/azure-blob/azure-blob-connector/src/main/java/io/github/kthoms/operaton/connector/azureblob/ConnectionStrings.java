/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

/** Reads what the store needs to know from a storage account connection string. */
final class ConnectionStrings {

    private ConnectionStrings() {}

    /** Whether the connection string carries an account key (so SAS URLs can be signed with it). */
    static boolean hasAccountKey(String connectionString) {
        return setting(connectionString, "AccountKey") != null;
    }

    /** The SAS token of the connection string, without a leading {@code ?}; {@code null} when absent. */
    static String sharedAccessSignature(String connectionString) {
        String token = setting(connectionString, "SharedAccessSignature");
        return token != null && token.startsWith("?") ? token.substring(1) : token;
    }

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
