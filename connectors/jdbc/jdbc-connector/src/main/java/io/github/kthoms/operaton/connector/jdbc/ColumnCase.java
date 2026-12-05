/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jdbc;

import java.util.Locale;

/** How column labels are turned into result map keys. Databases differ (PostgreSQL lower-case, H2 upper-case). */
public enum ColumnCase {
    /** Use the label exactly as the driver reports it. */
    AS_IS,
    LOWER,
    UPPER;

    public String apply(String label) {
        return switch (this) {
            case AS_IS -> label;
            case LOWER -> label.toLowerCase(Locale.ROOT);
            case UPPER -> label.toUpperCase(Locale.ROOT);
        };
    }

    public static ColumnCase parse(Object value) {
        if (value instanceof ColumnCase c) {
            return c;
        }
        String text = String.valueOf(value).trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return valueOf(text);
        } catch (IllegalArgumentException e) {
            throw new JdbcConnectorException(
                    "Unknown columnCase '" + value + "'; supported: " + java.util.Arrays.toString(values()));
        }
    }
}
